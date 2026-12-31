// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.*;
import static org.cgse.core.CheckedAmounts.gcd;
import static org.cgse.core.CheckedAmounts.product;
import static org.cgse.core.CheckedAmounts.quotient;

/**
 * Sparse, exact dual simplex for integral stock inequalities. A row means
 *
 *   divisor * basic = stock - demand + sum(a[j] * nonbasic[j]).
 *
 * In a stock solve all variables are nonnegative integers, including the end stocks and
 * surplus variables introduced by cuts. Initial nonbasic variables are the
 * firing counts, slot choices and terminal purchases or a period multiplier.
 * Each objective variable costs one, so the initial dictionary is dual
 * feasible even for a negative target balance. Only rows incident to an entering variable are touched.
 *
 * Supply proposals need a stronger test than minimizing the sum. After
 * saving the integral point, minimize each positive purchase separately.
 * The primal pivots reuse the same feasible basis and the same integer
 * cuts, with every other purchase free. No failure of this proposal is
 * transferred to any other formulation or interpreted as infeasibility.
 */
final class CountDualTableau implements AutoCloseable {
    private enum Phase { BUILD, NORMALIZE, PROPAGATE, BOUNDS, SHIFT, CHOOSE, LEAVING, DUAL, COVER, CUT, TRAP, DEBIT, CHECK, PRIMAL, RATIO, TRANSLATE, NEXT, ADD, SCALE, DIVIDE, DONE }

    // One sparse cell belongs to a row and a column. Only rows need a
    // key index. Column scans, removal and the common "take first
    // affected row" operation follow links without another lookup.
    private static final class Column {
        Cell first, last;
        int size;
        boolean credit;

        void link(Cell item) {
            if (last == null) first = item;
            else last.below = item;
            item.above = last;
            last = item;
            size++;
        }

        void unlink(Cell item) {
            if (item.above == null) first = item.below;
            else item.above.below = item.below;
            if (item.below == null) last = item.above;
            else item.below.above = item.above;
            size--;
        }
    }

    private static final class Cell {
        final Row row;
        final int variable;
        // The current coefficient is value * (row.weight / weight).
        // The row weight grows only by exact positive integer factors.
        // It can be reset when a complete pass rewrites every term.
        private BigInteger value;
        private int weight;
        Cell prev, next, above, below, link;

        BigInteger coefficient() {
            if (weight == row.weight) return value;
            value = times(value, row.weight / weight);
            weight = row.weight;
            return value;
        }

        private static BigInteger times(BigInteger x, int factor) {
            if (x.bitLength() <= 31 + Integer.numberOfLeadingZeros(factor))
                return valueOf(x.longValue() * factor);
            return x.multiply(valueOf(factor));
        }

        Cell(Row row, int variable, BigInteger value) {
            this.row = row;
            this.variable = variable;
            this.value = value;
            weight = row.weight;
            row.bits = Math.max(row.bits, value.bitLength());
        }
    }

    private static final class Row {
        Cell first, last;
        Cell[] buckets;
        int size, capacity;
        int weight = 1, bits;
        BigInteger rhs, divisor = ONE;
        BigInteger fraction;
        int basic;
        int producer = -1;
        int propagatedAt = -1, strengthenedAt = -1;
        int positive, creditTerms, paidGains;
        long rank;

        Row(int basic, BigInteger rhs) {
            this.basic = basic;
            this.rhs = rhs;
        }

        private void chain(Cell t) {
            int k = t.variable & (buckets.length - 1);
            t.link = buckets[k];
            buckets[k] = t;
        }

        Cell lookup(int key) {
            if (size == 0) return null;
            for (Cell t = buckets[key & (buckets.length - 1)]; t != null; t = t.link) {
                if (key == t.variable) return t;
            }
            return null;
        }

        BigInteger coefficient(int variable) {
            var x = lookup(variable);
            return x == null ? ZERO : x.coefficient();
        }

        void add(Cell t) {

            if (buckets == null) buckets = new Cell[4];
            else if (size == buckets.length) {
                buckets = new Cell[size * 2];
                for (Cell i = first; i != null; i = i.next) chain(i);
            }
            chain(t);
            if (last == null) first = t;
            else last.next = t;
            t.prev = last;
            last = t;
            size++;
            capacity = Math.max(capacity, size);
        }

        // Once ADD has applied scale to a cell in the intersection,
        // place it after the remaining unscaled prefix. New terms are
        // already appended, and deleting a zero shortens the prefix.
        void moveToTail(Cell t) {
            if (last == t) return;
            if (t.prev == null) first = t.next;
            else t.prev.next = t.next;
            t.next.prev = t.prev;
            t.prev = last;
            t.next = null;
            last.next = t;
            last = t;
        }

        void remove(Cell t) {
            int k = t.variable & (buckets.length - 1);
            if (buckets[k] == t) buckets[k] = t.link;
            else {
                Cell prior = buckets[k];
                while (prior.link != t) prior = prior.link;
                prior.link = t.link;
            }
            if (t.prev == null) first = t.next;
            else t.prev.next = t.next;
            if (t.next == null) last = t.prev;
            else t.next.prev = t.prev;
            size--;
        }
    }

    private final PlanningBudget budget;
    private final int variables;
    private final boolean rational;
    private final List<Column> incident = new ArrayList<>();
    private final List<Row> basis = new ArrayList<>();
    private final Deque<Row> scaled = new ArrayDeque<>();
    private final Deque<Row> forced = new ArrayDeque<>();
    private BigInteger[] offset;
    private int activated;
    private long propagationCredit;
    private final Row cost = new Row(-1, ZERO);
    // Rows leave the ordered set before their coefficients change.
    // Recompute the key in enqueue() when a deficit becomes active.
    private final SortedSet<Row> negative;
    private final SortedSet<Row> fractional = new TreeSet<>((a, b) -> {
        int c = Integer.compare(a.size, b.size);
        if (c != 0) return c;
        c = compareProducts(b.fraction, a.divisor, a.fraction, b.divisor);
        return c != 0 ? c : Integer.compare(a.basic, b.basic);
    });

    private Phase phase = Phase.BUILD, afterDivide;
    private int pivots, cuts, entering, leaving, goal = -1;
    private Row separator;
    private int unscaled;
    private boolean deferredScale, reversing;
    private long pricedSupport = -1;
    private int[] priceOrder;
    private long memory;
    private boolean attained, roundedFloor;
    private boolean observePeriod, observeExchange, includeIntegral, relaxation, repairRequested, atRepair;
    private StockBounds bounds;
    private Row pivot, row, companion;
    private Cell terms;
    private Cell candidate;
    private Cell rival;
    private boolean widthFirst, observeStall, stalled, ratioTied;
    private int watchIn, watchOut, watchRows, tiedPivots;
    private boolean bland;
    private Iterator<Row> deficits;
    private int improvedAt, leastFractional = Integer.MAX_VALUE;
    private long width, bestWidth;
    private int leftWidth;
    private Iterator<Debit> payments;
    private BigInteger rate, activation;
    private int guard;
    private Iterator<Integer> surplus;
    private Iterator<CountStockTrap.Cut> traps;
    private BigInteger price, gain, largest, multiple, scale, common, demand, complement, threshold;

    CountDualTableau(int variables, PlanningBudget budget) {
        this(variables, budget, false);
    }

    // Nonnegative material prices are continuous. The certificate
    // checker needs a rational witness and cannot use any integer
    // rounding, including initial propagation and cover cuts.
    static CountDualTableau prices(int variables, PlanningBudget budget) {
        return new CountDualTableau(variables, budget, true);
    }

    private CountDualTableau(int variables, PlanningBudget budget, boolean rational) {
        this.rational = rational;
        Comparator<Row> sparse = Comparator.comparingLong((Row r) -> r.rank).thenComparingInt(r -> -r.basic);
        // A negative basic value with no incoming gain is already a
        // separator. Don't fill the dictionary with unrelated pivots.
        negative = new TreeSet<>(rational
                ? Comparator.comparingInt((Row r) -> r.positive == 0 ? 0 : 1).thenComparing(sparse)
                : sparse);
        this.budget = budget;
        this.variables = variables;
        if (reserve(1024L + variables * 320L)) {
            offset = new BigInteger[variables];
            for (int i = 0; i < variables; i++) {
                incident.add(new Column());
                basis.add(null);
            }
        }
    }

    private boolean reserve(long bytes) {
        if (phase == Phase.DONE || !budget.tryReserve(bytes)) {
            phase = Phase.DONE;
            return false;
        }
        memory += bytes;
        return true;
    }

    // The dispatch check already pays for ordinary small coefficients.
    // Cross products and binary GCD can take quadratic word work. Account
    // for that growth before starting an expensive elementary operation.
    private boolean arithmetic(int bits) {
        if (bits <= 128) return true;
        long words = (bits + 63L) >>> 6;
        long work = words * words - 4;
        if (work > budget.remainingWork()) { phase = Phase.DONE; return false; }
        budget.charge(work);
        return true;
    }

    // The caller charges row creation and each input coefficient.
    boolean begin(BigInteger opening) {
        if (!reserve(640L + (opening.bitLength() >>> 3))) return false;
        row = new Row(basis.size(), opening);
        if (phase == Phase.BUILD) common = opening.abs();
        basis.add(row);
        incident.add(new Column());
        return true;
    }

    boolean term(int variable, BigInteger coefficient) {
        if (phase == Phase.BUILD) {
            if (!common.equals(ONE)) common = gcd(common, coefficient);
            if (coefficient.signum() > 0) row.producer = row.producer == -1 ? variable : -2;
        }
        return coefficient.signum() == 0 || insert(row, variable, coefficient);
    }

    // Projected price inequalities may contain the same variable in
    // several source rows. Ordinary tableau input stays duplicate-free.
    boolean priceTerm(int variable, BigInteger coefficient) {
        if (!rational || phase != Phase.BUILD) return false;
        var old = row.lookup(variable);
        return term(variable, old == null ? coefficient : coefficient.add(remove(old)));
    }

    boolean minimize(int variable) {
        return phase == Phase.BUILD && insert(cost, variable, ONE);
    }

    boolean purchase(int variable) { return purchase(variable, null); }

    // The purchase occurs in this row only. Substitute p = floor + q,
    // q >= 0. The constant drops out of the objective, but count() and
    // checkMinimum() continue to use the original purchase coordinates.
    boolean purchase(int variable, BigInteger floor) {
        if (floor != null) {
            row.rhs = row.rhs.add(floor);
            offset[variable] = floor;
        }
        if (!stockFactor.equals(ONE)) stockFactor = gcd(stockFactor, row.rhs);
        incident.get(variable).credit = true;
        return minimize(variable) && term(variable, ONE);
    }

    private boolean insert(Row r, int variable, BigInteger coefficient) {
        if (r.lookup(variable) != null) throw new IllegalArgumentException("Duplicate column");
        return insertNew(r, variable, coefficient);
    }

    private boolean insertNew(Row r, int variable, BigInteger coefficient) {
        var column = incident.get(variable);
        // The row buckets retain peak capacity after removals. There
        // is no additional per-column backing array. Leave the limb
        // allowance charged when recycling the fixed cell charge.
        if (!reserve(232L + (coefficient.bitLength() >>> 3) + (r.size >= r.capacity ? 48 : 0))) return false;
        var item = new Cell(r, variable, coefficient);
        r.add(item);
        column.link(item);
        if (coefficient.signum() > 0) r.positive++;
        if (column.credit) {
            r.creditTerms++;
            if (coefficient.signum() > 0) r.paidGains++;
        }
        return true;
    }

    private BigInteger remove(Cell t) {
        var value = t.coefficient();
        var column = incident.get(t.variable);
        if (value.signum() > 0) t.row.positive--;
        if (column.credit) {
            t.row.creditTerms--;
            if (value.signum() > 0) t.row.paidGains--;
        }
        t.row.remove(t);
        column.unlink(t);
        budget.release(232);
        memory -= 232;
        return value;
    }

    // Streamed exchange inequalities have no observed surplus variable.
    // After moving fixed lots to the RHS, g divides every remaining
    // coefficient. Thus b + g*x >= 0 iff floor(b/g) + x >= 0 for integral
    // x, also when b < 0. A unique producer already has a rounded lower
    // bound in propagate(). Keep its original row for pivot selection.
    boolean endExchange(BigInteger opening) {
        if (phase != Phase.BUILD || row.rhs.signum() != 0) throw new IllegalStateException();
        if (opening.bitLength() >= 8 && !reserve(opening.bitLength() >>> 3)) return false;
        row.rhs = opening;
        if (!common.equals(ONE)) {
            if (!arithmetic(Math.max(common.bitLength(), opening.bitLength()))) return false;
            if (!rational && common.signum() > 0 && row.producer < 0)
                row.rhs = opening.subtract(opening.mod(common));
            else common = gcd(common, opening);
        }
        end();
        return true;
    }

    void end() {
        if (pricedSupport >= 0) pricedSupport += row.size;
        // Material units (e.g. mB) must not enlarge the integer lattice.
        // Stock users retain the multiplier needed to undo this scale.
        if (common.compareTo(ONE) > 0) {
            row.divisor = common;
            scaled.addLast(row);
        } else initial(row);
    }

    private void normalize() {
        if (scaled.isEmpty()) { phase = Phase.PROPAGATE; return; }
        row = scaled.removeFirst();
        common = row.divisor;
        row.rhs = quotient(row.rhs, common);
        row.divisor = ONE;
        afterDivide = Phase.NORMALIZE;
        terms = row.first;
        phase = Phase.DIVIDE;
    }

    private static long importance(int first, int second) {
        return ((long) first << 32) | (second & 0xffffffffL);
    }

    private void enqueue(Row r) {
        // Snapshot the key before insertion. Reading a live cost from
        // the comparator would invalidate the ordering after a pivot.
        // While the dual bill is zero, count producers separately from
        // original purchase columns. Once positive, prefer short rows
        // unless restoring the common pools of a recurring order.
        // Every coefficient still participates in the exact ratio test.
        if (cost.rhs.signum() == 0) r.rank = importance(r.positive - r.paidGains, r.size);
        else if (includePurchases) r.rank = importance(r.positive, r.size);
        else r.rank = importance(r.size, r.positive);
        negative.add(r);
    }

    private void initial(Row r) {
        if (r.rhs.signum() >= 0) return;
        enqueue(r);
        if (!rational && r.producer >= 0 && cost.lookup(r.producer) == null) forced.addLast(r);
    }

    /**
     * A negative balance with a sole provider forces an integral production
     * floor, even if that producer participates in a feedback component.
     * Shift the origin of this count and subtract its inputs immediately.
     * A later consumer may raise that floor again. Revisit the row only
     * after another column has acquired a positive floor. Charge revisits
     * against the actual incidence cost of the first visits: iterating a
     * feedback component to convergence need not terminate. The residual
     * inequalities remain in the dictionary even when we stop early.
     */
    private void propagate() {
        if (candidate == null) {
            var r = forced.pollFirst();
            if (r == null) { phase = bounds == null ? Phase.CHOOSE : Phase.BOUNDS; return; }
            if (r.producer < 0 || r.rhs.signum() >= 0) return;
            entering = r.producer;
            var column = incident.get(entering);
            if (r.propagatedAt < 0) propagationCredit += column.size;
            else {
                if (r.propagatedAt == activated || propagationCredit < column.size) return;
                // Extra integer rounding can steer a fractional point away
                // from a simple period. Prefer the original LP relaxation
                // when open deficits outnumber the objective columns.
                if (observePeriod && negative.size() > cost.size) return;
                propagationCredit -= column.size;
            }
            multiple = CheckedAmounts.ceilDiv(r.rhs.negate(), r.coefficient(entering));
            var min = offset[entering];
            if (min == null) activated++;
            r.propagatedAt = activated;
            offset[entering] = min == null ? multiple : min.add(multiple);
            candidate = column.first;
        } else {
            var r = candidate.row;
            var a = candidate.coefficient();
            candidate = candidate.below;
            if (!arithmetic(Math.max(multiple.bitLength(), a.bitLength()))) return;
            boolean deficit = r.rhs.signum() < 0;
            r.rhs = r.rhs.add(a.multiply(multiple));
            if (!deficit) initial(r);
            else if (r.rhs.signum() >= 0) negative.remove(r);
        }
    }

    /**
     * For tightly coupled conversions a purchase ceiling on one row can
     * force a supplier on another, even when neither supplier is unique.
     * Sweep both ways once. In a feedback graph iterating to a fixed point
     * can cost as much as firing each action individually.
     */
    void propagateBounds() {
        if (reserve(320L + 192L * variables)) bounds = new StockBounds();
    }

    private final class StockBounds {
        final BigInteger[] low = new BigInteger[variables], high = new BigInteger[variables];
        int cursor = variables, unknown;
        boolean reverse, changed, applying;
        BigInteger maximum;
        Cell arcs;
        boolean inRow;

        private BigInteger floor(int i) { return low[i] == null ? ZERO : low[i]; }

        private void advance() {
            arcs = null;
            inRow = false;
            applying = false;
            if (reverse) cursor--;
            else cursor++;
        }

        void step() {
            if (!inRow) {
                if (cursor == basis.size() && changed) {
                    reverse = true;
                    cursor--;
                }
                if (cursor < variables || cursor == basis.size()) {
                    cursor = 0;
                    phase = Phase.SHIFT;
                    return;
                }
                row = basis.get(cursor);
                maximum = row.rhs;
                unknown = -1;
                arcs = row.first;
                inRow = true;
            }
            if (arcs == null) {
                if (applying) advance();
                else if (unknown < 0 && maximum.signum() < 0) phase = Phase.DONE;
                else {
                    arcs = row.first;
                    applying = true;
                }
                return;
            }
            var term = arcs;
            arcs = arcs.next;
            int i = term.variable;
            var a = term.coefficient();
            if (!applying) {
                var x = a.signum() < 0 ? floor(i) : high[i];
                if (x == null) {
                    if (unknown >= 0) advance();
                    else unknown = i;
                } else if (x.signum() > 0 && arithmetic(Math.max(x.bitLength(), a.bitLength()))) {
                    maximum = maximum.add(a.multiply(x));
                }
                return;
            }
            // Maximum possible surplus H. A variable can retreat at
            // most floor(H/|a|) from its favorable endpoint. With one
            // unbounded producer we evaluated H at zero for that column.
            if (unknown >= 0 && unknown != i || !arithmetic(Math.max(maximum.bitLength(), a.bitLength()))) return;
            if (a.signum() < 0) {
                var hi = floor(i).add(maximum.divide(a.negate()));
                if (high[i] == null || hi.compareTo(high[i]) < 0) { high[i] = hi; changed = true; }
            } else {
                if (unknown >= 0 && maximum.signum() >= 0) return;
                var lo = unknown < 0 ? high[i].subtract(maximum.divide(a)) : CheckedAmounts.ceilDiv(maximum.negate(), a);
                if (lo.compareTo(floor(i)) > 0) { low[i] = lo; changed = true; }
            }
        }

        void shift() {
            if (candidate == null) {
                if (cursor == variables) { phase = Phase.CHOOSE; return; }
                entering = cursor++;
                multiple = low[entering];
                if (multiple == null) return;
                // The omitted objective constant is integral. count() and
                // checkMinimum() already restore the full offset.
                var base = offset[entering];
                offset[entering] = base == null ? multiple : base.add(multiple);
                candidate = incident.get(entering).first;
            } else {
                var r = candidate.row;
                var a = candidate.coefficient();
                candidate = candidate.below;
                if (r.basic < 0) return;
                if (!arithmetic(Math.max(multiple.bitLength(), a.bitLength()))) return;
                if (r.rhs.signum() < 0) negative.remove(r);
                r.rhs = r.rhs.add(a.multiply(multiple));
                if (r.rhs.signum() < 0) enqueue(r);
            }
        }
    }

    int stockVariable() { return row.basic; }

    // Read immediately before end() normalizes a stock inequality.
    BigInteger stockUnit() { return common.signum() == 0 ? ONE : common; }

    // A physical order must raise at least one of these balances above
    // its current value. For a basic balance this requires increasing
    // a nonbasic with positive coefficient, even with a nonzero constant.
    // Nonbasics start at zero and all are integral (including cut slacks),
    // so the union of these positive supports must sum to at least one.
    // If conditional on a positive action count, also allow its negative
    // support. A nonbasic action cannot decrease from its current floor.
    void requireTraps(List<CountStockTrap.Cut> stocks) {
        if (!attained || goal >= 0 || stocks.isEmpty()) throw new IllegalStateException();
        attained = false;
        phase = Phase.TRAP;
        traps = stocks.iterator();
        nextTrap();
    }

    record Debit(int variable, BigInteger amount) {}

    /** The physical oracle established that no firing of this action can
     * open in this stock model. At an integral dictionary with
     * d*x = b + a*z and x > 0, impose -d*x >= 0. The debit translation
     * cancels d exactly, so this cuts every positive x, not one basis.
     * A positive propagated offset already excludes zero in this view. */
    void excludeUnfunded(int action) {
        if (!attained || goal >= 0 || action < 0 || action >= variables) throw new IllegalStateException();
        if (offset[action] != null && offset[action].signum() > 0) {
            attained = false;
            phase = Phase.DONE;
            return;
        }
        var source = basis.get(action);
        if (source == null || source.rhs.signum() <= 0) throw new IllegalStateException();
        requirePayment(List.of(new Debit(action, source.divisor.negate())), source.rhs, -1, ZERO);
    }

    /**
     * Separate an unpaid prefix in the current integral dictionary. While
     * the protected action count does not decrease, the weighted expression
     * must rise by at least deficit. Otherwise some nonbasic in the negative
     * support of that count rises by at least one. Adding the full required
     * stock on each such column is valid since the expression is nonnegative.
     *
     * Translate differences, so fixed offsets cancel. Round each coefficient
     * upwards, including negative coefficients. This only relaxes the cut on
     * nonnegative variables and avoids a common denominator across many rows.
     */
    void requirePayment(List<Debit> payment, BigInteger deficit, int action, BigInteger required) {
        if (!attained || goal >= 0 || deficit.signum() <= 0) throw new IllegalStateException();
        attained = false;
        phase = Phase.DEBIT;
        if (!begin(deficit.negate())) return;
        terms = null;
        payments = payment.iterator();
        guard = action;
        activation = required;
    }

    private void debit() {
        int id;
        BigInteger weight;
        if (terms != null) {
            var t = takeTerm();
            var a = t.coefficient();
            if (rate == null) {
                if (a.signum() >= 0) return;
                weight = activation;
            } else {
                var d = t.row.divisor;
                if (!arithmetic(Math.max(a.bitLength() + rate.bitLength(), d.bitLength()))) return;
                weight = product(a, rate);
                if (!d.equals(ONE)) {
                    var qr = weight.divideAndRemainder(d);
                    weight = qr[1].signum() > 0 ? qr[0].add(ONE) : qr[0];
                }
                if (weight.signum() == 0) return;
            }
            id = t.variable;
        } else if (payments.hasNext()) {
            var payment = payments.next();
            id = payment.variable();
            weight = payment.amount();
            var source = basis.get(id);
            if (source != null) {
                terms = source.first;
                rate = weight;
                return;
            }
        } else if (guard >= 0) {
            var source = basis.get(guard);
            guard = -1;
            // A nonbasic action is already at its nonnegative floor.
            if (source != null && source.positive < source.size) {
                terms = source.first;
                rate = null;
            }
            return;
        } else {
            payments = null;
            activation = rate = null;
            track(row);
            phase = Phase.CHOOSE;
            return;
        }
        var old = row.lookup(id);
        if (old != null) weight = weight.add(remove(old));
        if (weight.signum() != 0) insertNew(row, id, weight);
    }

    private void nextTrap() {
        if (!begin(ONE.negate())) return;
        var cut = traps.next();
        surplus = cut.increases().iterator();
        guard = cut.guard();
        var source = guard < 0 ? null : basis.get(guard);
        terms = source == null ? null : source.first;
    }

    private void trap() {
        int j;
        if (terms != null) {
            var term = takeTerm();
            if (term.coefficient().signum() != (guard < 0 ? 1 : -1)) return;
            j = term.variable;
        } else if (surplus.hasNext()) {
            guard = -1;
            j = surplus.next();
            var basic = basis.get(j);
            if (basic != null) {
                terms = basic.first;
                return;
            }
        } else {
            surplus = null;
            terms = null;
            track(row);
            // All cuts refer to the same point. Translate them before
            // pivoting, while the nonbasic origin is unchanged.
            if (traps.hasNext()) nextTrap();
            else { traps = null; phase = Phase.CHOOSE; }
            return;
        }
        if (row.lookup(j) == null) insert(row, j, ONE);
    }

    /** Yield at a primal-feasible dictionary, before separating more rows.
     * A fractional solution is never an attained count vector. */
    // Only the optional all-source proposal has an independent way to
    // recover a paid plan. A proof LP or the slot matcher must never yield
    // an unfinished basis to a caller expecting an exact answer.
    void observePricedFill() { pricedSupport = 0; }

    private boolean includePurchases;
    // A common factor of the request and the opening purchase rows
    // hints at repeated demand. It does not restrict recipe counts.
    private BigInteger stockFactor = ONE;

    void periodStock(BigInteger target) { stockFactor = target; }

    // After restoring shared stock rows, a purchase is also a positive
    // direction. Prioritize rows with the fewest ways to cover a deficit.
    void rankBySupply() { includePurchases = true; }

    private long spentOnBill, cutStart = -1;
    private boolean tryExchange;

    /**
     * Only an incumbent-backed Pareto search calls this. Forecast the
     * remaining fractional backlog with the observed work per cut and the
     * size of the arithmetic. This can retire a proposal, never a proof.
     */
    boolean preferExchange(long spent) {
        if (tryExchange) return true;
        spentOnBill = spent;
        if (phase == Phase.DONE || attained || goal >= 0 || pricedSupport <= 0 || cuts == 0 ||
                fractional.isEmpty() || cost.rhs.signum() <= 0) return false;
        if (cutStart < 0) cutStart = spent;
        // As with period pricing, give the first cheap cuts a full turn.
        if (cuts < Integer.SIZE - Integer.numberOfLeadingZeros(variables)) return false;
        long used = spent - cutStart;
        if (used < 8L * pricedSupport) return false;
        int words = Math.max(1, cost.rhs.bitLength() / Long.SIZE);
        // Compare another pass at the observed throughput to the cost
        // already invested here. Other active arms cannot shorten it.
        if ((double) used * fractional.size() * words <= (double) spent * cuts) return false;
        budget.note("stock_balance", "slow_cuts; spent=" + used + "; cuts=" + cuts +
                "; fractional=" + fractional.size());
        return true;
    }

    private boolean expensivePivot(long degree) {
        if (spentOnBill == 0 || cuts != 0 || fractional.isEmpty()) return false;
        long pending = fractional.size();
        // When very few fractional rows can participate in the pivot,
        // even a run of equally narrow updates can exceed a sparse pass.
        if (cost.rhs.signum() > 0 && pending > 2 * (degree + pivot.size) &&
                pending * Math.min(degree, pivot.size) > pricedSupport) return true;
        // Above the two-word fast path, charge a limb product instead
        // of treating a wide exact pivot as a single-word update.
        int bits = Math.max(pivot.rhs.bitLength(), pivot.bits);
        if (bits <= 2 * Long.SIZE || degree * pivot.size <= pricedSupport ||
                pending * pending <= pricedSupport) return false;
        long words = (bits + 63L) / Long.SIZE;
        return (double) degree * pivot.size * words * (words - 1) > spentOnBill;
    }

    void observePeriod() { observePeriod = true; }
    void observeExchange() { observeExchange(false); }
    void observeExchange(boolean includeIntegral) {
        this.includeIntegral = includeIntegral;
        observeExchange = true;
    }
    boolean periodPending() { return observePeriod; }
    boolean atRelaxation() { return relaxation; }

    // In a physical system a single dense stock pool can dominate
    // elimination. Compare incident widths. For synthetic slot columns
    // and secondary models prefer sparse integral firings directly.
    void preferWidth(boolean watch) {
        widthFirst = true;
        observeStall = watch;
    }

    boolean stalled() { return stalled; }

    void observeRepair() { repairRequested = true; }
    boolean atRepair() { return atRepair; }

    boolean denseRepair() {
        long pending = fractional.size();
        return atRepair && pending * (pending - 1) / 2 > variables;
    }

    boolean fractional(int variable) {
        var r = basis.get(variable);
        return r != null && r.fraction != null;
    }

    /**
     * A nonnegative integral basic purchase with no negative terms cannot
     * be reduced by any nonbasic move. This read-only test neither pivots
     * nor destroys the suspended integer search. A null result gives no
     * lower bound, in particular for two interchangeable raw purchases.
     */
    BigInteger fixedCredit(int variable) {
        if (!relaxation) throw new IllegalStateException();
        var r = basis.get(variable);
        if (r != null && r.rhs.signum() > 0 &&
                (r.positive != r.size || r.rhs.remainder(r.divisor).signum() != 0)) return null;
        return count(variable);
    }

    int pivots() { return pivots; }

    /** A failed dual pivot can suggest a separating combination of the
     * normalized input rows. The caller must check it on the original model.
     * Resource exhaustion, integrality cuts and incomplete pivots don't qualify. */
    boolean hasSeparator() { return separator != null; }

    BigInteger separatorWeight(int input) {
        if (separator == null) throw new IllegalStateException();
        int slack = variables + input;
        return separator.basic == slack ? separator.divisor : separator.coefficient(slack).negate();
    }
    private int separationWindow() { return Integer.SIZE - Integer.numberOfLeadingZeros(variables); }

    // Dispatch hint only. The objective omits integral purchase offsets.
    boolean zeroCreditPrice() { return cost.rhs.signum() == 0; }

    // The first separation window exposes the primitive-period option.
    // A second one with no credit required is a scheduling signal only.
    boolean stalledAtZeroCredit() {
        return zeroCreditPrice() && cuts >= 2 * separationWindow();
    }

    // These sets are disjoint. Compare outstanding repairs with the
    // original decision columns at the end of a speculative turn. A
    // single pivot can fix many rows, so this is only a scheduling hint.
    boolean unsettledBasis() {
        return !negative.isEmpty() && !fractional.isEmpty() &&
                negative.size() > variables - fractional.size();
    }

    int cuts() { return cuts; }
    boolean attained() { return attained; }

    ExactRational price(int variable) {
        if (!rational || !attained) throw new IllegalStateException();
        var r = basis.get(variable);
        return r == null ? ExactRational.ZERO : new ExactRational(r.rhs, r.divisor);
    }

    BigInteger count(int variable) {
        if (rational) throw new IllegalStateException();
        var r = basis.get(variable);
        var x = r == null ? ZERO : r.divisor.equals(ONE) ? r.rhs : r.rhs.divide(r.divisor);
        return variable < variables && offset[variable] != null ? x.add(offset[variable]) : x;
    }

    // Reoptimization can leave the primal solution fractional. The
    // purchase must still exceed (requested - 1) in that relaxation.
    void checkMinimum(int variable, BigInteger requested) {
        if (!attained || requested.signum() <= 0) throw new IllegalStateException();
        threshold = requested.subtract(ONE);
        if (variable < variables && offset[variable] != null) {
            threshold = threshold.subtract(offset[variable]);
            if (threshold.signum() < 0) return;
        }
        goal = variable;
        attained = false;
        phase = Phase.CHECK;
    }

    private void track(Row r) {
        if (r.basic < 0 || goal >= 0) return;
        if (r.rhs.signum() < 0) enqueue(r);
        // Price and separation problems accept fractional witnesses.
        // Their denominators must not fill the integer cut queue or
        // change pivot ties as if a cut were pending.
        else if (!rational && r.basic < variables && !r.divisor.equals(ONE)) {
            var residue = r.rhs.remainder(r.divisor);
            if (residue.signum() != 0) {
                r.fraction = residue.min(r.divisor.subtract(residue));
                fractional.add(r);
            }
        }
    }

    private void untrack(Row r) {
        if (r.basic < 0 || goal >= 0) return;
        if (r.rhs.signum() < 0) negative.remove(r);
        else if (r.fraction != null) {
            fractional.remove(r);
            r.fraction = null;
        }
    }

    boolean step() {
        return step(true);
    }

    boolean step(boolean mayPivot) {
        stalled = atRepair = relaxation = false;
        for (int i = 0; phase != Phase.DONE && i < 32; i++) {
            if (!mayPivot && phase != Phase.CHECK && phase != Phase.PRIMAL) {
                phase = Phase.DONE;
                break;
            }
            budget.check();
            switch (phase) {
                case BUILD, NORMALIZE -> normalize();
                case PROPAGATE -> propagate();
                case BOUNDS -> bounds.step();
                case SHIFT -> bounds.shift();
                case CHOOSE -> {
                    if (repairRequested && companion == null && negative.isEmpty()) {
                        repairRequested = false;
                        // A full-vector lift is speculative. A small backlog
                        // tends to clear with a few sparse pivots. Compare
                        // pair interactions with the width of the pass.
                        long pending = fractional.size();
                        if (cost.rhs.signum() == 0 && pending * pending > variables) {
                            atRepair = true;
                            return false;
                        }
                    }
                    // Let inexpensive cuts settle before rebuilding a second
                    // matrix. Grow that head start logarithmically with width.
                    if (observePeriod && companion == null && negative.isEmpty() &&
                            (!fractional.isEmpty() || observeExchange && includeIntegral)) {
                        if (cuts >= separationWindow()) observePeriod = false;
                        if (observeExchange || !observePeriod) {
                            observeExchange = false;
                            relaxation = true;
                            return false;
                        }
                    }
                    // Only compare feasible bases, after giving the period
                    // model first refusal on the same separation window.
                    if (observeStall && companion == null && negative.isEmpty() && !fractional.isEmpty()) {
                        if (fractional.size() < leastFractional) {
                            leastFractional = fractional.size();
                            improvedAt = cuts;
                        } else if (ratioTied && cuts - improvedAt >= separationWindow()) {
                            observeStall = false;
                            stalled = true;
                            return false;
                        }
                    }
                    choose();
                }
                case LEAVING -> leaving();
                case DUAL -> dual();
                case COVER -> cover();
                case CUT -> cut();
                case TRAP -> trap();
                case DEBIT -> debit();
                case CHECK -> check();
                case PRIMAL -> primal();
                case RATIO -> ratio();
                case TRANSLATE -> translate();
                case NEXT -> next();
                case ADD -> add();
                case SCALE -> scale();
                case DIVIDE -> divide();
                default -> throw new IllegalStateException();
            }
        }
        return phase == Phase.DONE;
    }

    // A repeated zero-price exchange can indicate a degenerate cycle.
    // Sample at doubling intervals to catch cycles of any period in
    // constant space. A repeat changes only the pivot rule.
    private void observeDegeneratePivot(int in, int out) {
        if (bland) return;
        if (price.signum() != 0 || watchRows != basis.size()) tiedPivots = 0;
        if (price.signum() != 0) return;
        if (tiedPivots != 0 && watchIn == in && watchOut == out) bland = true;
        tiedPivots++;
        if ((tiedPivots & (tiedPivots - 1)) == 0) {
            watchIn = in;
            watchOut = out;
            watchRows = basis.size();
        }
    }

    // Dual Bland order. Scan one deficit per charged step. The active
    // dictionary cannot change until the leaving row has been chosen.
    private void leaving() {
        var candidate = deficits.next();
        if (candidate.basic < pivot.basic) pivot = candidate;
        if (!deficits.hasNext()) {
            deficits = null;
            beginDual();
        }
    }

    private void beginDual() {
        common = pivot.divisor;
        if (!common.equals(ONE)) {
            if (!arithmetic(Math.max(common.bitLength(), pivot.rhs.bitLength()))) return;
            common = gcd(common, pivot.rhs);
        }
        entering = -1;
        largest = ZERO;
        terms = pivot.first;
        phase = Phase.DUAL;
    }

    private void choose() {
        if (companion != null) {
            // This row belongs to the very same dictionary. Adding a
            // surplus row changes no basic count until the next pivot.
            var other = companion;
            companion = null;
            startCut(other);
            return;
        }
        if (!negative.isEmpty()) {
            pivot = negative.first();
            if (bland && negative.size() > 1) {
                deficits = negative.iterator();
                phase = Phase.LEAVING;
            } else beginDual();
        } else if (!rational && !fractional.isEmpty()) {
            // The unweighted sum of purchases is itself integral. Its
            // reduced costs give another valid modular equation, including
            // when the individual purchases can substitute for each other.
            var candidates = fractional.iterator();
            var first = candidates.next();
            if (!cost.divisor.equals(ONE)
                    && !arithmetic(Math.max(cost.rhs.bitLength(), cost.divisor.bitLength()))) return;
            if (!cost.divisor.equals(ONE) && cost.rhs.remainder(cost.divisor).signum() != 0) {
                companion = first;
                startCut(cost);
            } else {
                // Separate a pair before reoptimizing. Cutting every row
                // can fill a sparse dictionary with redundant incidences.
                if (candidates.hasNext()) companion = candidates.next();
                startCut(first);
            }
        } else {
            attained = true;
            phase = Phase.DONE;
        }
    }

    private void startCut(Row source) {
        pivot = source;
        if (!arithmetic(Math.max(source.rhs.bitLength(), source.divisor.bitLength()))) return;
        demand = source.rhs.mod(source.divisor);
        complement = source.divisor.subtract(demand);
        if (!begin(demand.multiply(complement).negate())) return;
        terms = source.first;
        common = row.rhs.abs();
        phase = Phase.CUT;
    }

    private Cell takeTerm() {
        var t = terms;
        terms = t.next;
        return t;
    }

    /**
     * A pivot can expose a deficit for an input that had no demand when
     * the initial floors were computed. In the current dictionary
     *
     *     d * basic = rhs + gain * x - sum(a[j] * y[j])  (a[j] >= 0)
     *
     * forces x >= ceil(-rhs / gain). Translate this nonbasic variable
     * instead of introducing a fractional basic count and filling its
     * whole column. Check the CURRENT signs too: a substitution may have
     * introduced another source even in an originally single-source row.
     */
    private boolean applyFloor() {
        if (rational || goal >= 0 || entering < 0 || entering >= variables ||
                pivot.producer != entering || pivot.strengthenedAt == pivots) return false;
        if (pivot.positive != 1 && pivot.positive - pivot.paidGains != 1) return false;
        // Keep the existing priced relaxation for paid alternatives. A
        // deferred exchange also uses the first fractional point to
        // reconstruct pooled lots; let it see that basis before rounding.
        if (price.signum() != 0 || cost.rhs.signum() > 0 ||
                observeExchange && includeIntegral && !fractional.isEmpty()) return false;
        if (!arithmetic(Math.max(pivot.rhs.bitLength(), gain.bitLength()))) return true;
        // If gain divides the deficit, rounding up the other positive
        // coefficients and dropping negative ones only weakens the LP
        // row. Usually skip this slack in the periodic retry. Keep a
        // single debit separate: the cover can pivot on supply without
        // linking that consumer to the rest of the basis immediately.
        if (pivot.positive != 1 && pivot.size - pivot.positive != 1 && !stockFactor.equals(ONE) &&
                (gain.equals(ONE) || pivot.rhs.remainder(gain).signum() == 0)) return false;
        // One translation per row per basis. Repeatedly tightening a
        // feedback loop without changing basis need not converge.
        pivot.strengthenedAt = pivots;
        var floor = CheckedAmounts.ceilDiv(pivot.rhs.negate(), gain);
        if (pivot.positive != 1) {
            // A purchase competes with the producer. Translating x would
            // remove paid solutions. For a*x + sum(c*y) >= d, a > 0,
            // use x + sum(ceil(c/a)*y for c > 0) >= ceil(d/a).
            // Dropping nonpositive terms and rounding up preserves every
            // nonnegative integer point, including ones that buy stock.
            roundedFloor = true;
            largest = gain;
            if (!begin(floor.negate())) return true;
            terms = pivot.first;
            phase = Phase.COVER;
            return true;
        }
        multiple = floor;
        var base = offset[entering];
        var next = base == null ? multiple : base.add(multiple);
        if (next.bitLength() > 256 && !reserve(next.bitLength() >>> 3)) return true;
        offset[entering] = next;
        candidate = incident.get(entering).first;
        phase = Phase.TRANSLATE;
        return true;
    }

    private void translate() {
        if (candidate == null) { phase = Phase.CHOOSE; return; }
        var r = candidate.row;
        var a = candidate.coefficient();
        if (!arithmetic(Math.max(r.rhs.bitLength(), Math.max(a.bitLength(), multiple.bitLength())))) return;
        var rhs = r.rhs.add(product(a, multiple));
        if (rhs.bitLength() > 256 && !reserve(rhs.bitLength() >>> 3)) return;
        candidate = candidate.below;
        untrack(r);
        r.rhs = rhs;
        track(r);
    }

    private void dual() {
        if (rival != null) { rank(); return; }
        if (terms == null) {
            if (applyFloor()) return;
            // The original deficit may sort ahead of its new cover.
            // Never separate it again in the same basis.
            if (!rational && entering >= 0 && pivot.strengthenedAt != pivots &&
                    !gain.equals(ONE) && preferCover()) {
                if (!arithmetic(Math.max(pivot.rhs.bitLength(), largest.bitLength()))) return;
                if (pivot.rhs.remainder(gain).signum() != 0 && pivot.rhs.remainder(largest).signum() != 0) {
                    pivot.strengthenedAt = pivots;
                    demand = pivot.rhs.negate().remainder(largest);
                    if (!begin(CheckedAmounts.ceilDiv(pivot.rhs.negate(), largest).multiply(demand).negate())) return;
                    terms = pivot.first;
                    phase = Phase.COVER;
                    return;
                }
            }
            startPivot();
            return;
        }
        var e = takeTerm();
        var q = e.coefficient();
        if (!common.equals(ONE)) {
            if (!arithmetic(Math.max(common.bitLength(), q.bitLength()))) return;
            common = gcd(common, q);
        }
        if (q.signum() <= 0) return;
        largest = largest.max(q);
        int j = e.variable;
        var c = cost.coefficient(j);
        if (entering >= 0) {
            if (!arithmetic(Math.max(pivot.rhs.bitLength(), Math.max(Math.max(q.bitLength(), gain.bitLength()),
                    Math.max(c.bitLength(), price.bitLength()))))) return;
            int cmp = compareProducts(c, gain, price, q);
            if (cmp > 0) return;
            if (cmp == 0) ratioTied = true;
            if (cmp == 0 && bland) {
                if (j > entering) return;
                cmp = -1;
            }
            if (cmp == 0 && !widthFirst) {
                if (!prefer(j, q)) return;
                cmp = -1;
            }
            // Prefer an integral entering value while the other basic
            // counts are still integral. The remaining rows can have
            // different divisors and must still be checked afterwards.
            if (cmp == 0 && fractional.isEmpty()) {
                boolean whole = pivot.rhs.remainder(gain).signum() == 0;
                boolean nextWhole = pivot.rhs.remainder(q).signum() == 0;
                if (whole && !nextWhole) return;
                if (nextWhole && !whole) cmp = -1;
            }
            if (cmp == 0) {
                int a = incident.get(j).size;
                int b = incident.get(entering).size;
                // Both columns touch the pivot. Each additional
                // incident row contributes at least one nonzero.
                if (a == 1 || b == 1) {
                    if (a > b) return;
                    if (a == b) {
                        int quality = Integer.compare(pivot.rhs.remainder(q).signum() == 0 ? 0 : 1,
                                pivot.rhs.remainder(gain).signum() == 0 ? 0 : 1);
                        if (quality > 0 || quality == 0 && j >= entering) return;
                    }
                    cmp = -1;
                } else if (bestWidth >= 0 && bestWidth < (long) pivot.size + a - 1) return;
            }
            if (cmp == 0) {
                rival = e;
                width = 0;
                var column = incident.get(bestWidth < 0 ? entering : j);
                leftWidth = column.size;
                candidate = column.first;
                rank();
                return;
            }
        }
        entering = j;
        price = c;
        gain = q;
        bestWidth = -1;
    }

    private boolean preferCover() {
        // At startup or when introducing a purchase, even a sparse
        // fractional step can spoil an otherwise integral point.
        if (fractional.isEmpty() && negative.size() == 1 && (pivots == 0 || price.signum() > 0)) return true;
        // The pivot can touch rows x columns coefficients. A rounded cut
        // costs a small number of linear passes over the two supports.
        // This estimate only selects a cut. It cannot certify a bound.
        long rows = incident.get(entering).size, columns = pivot.size;
        // Once fractional counts exist, another rounded cover can trade
        // one deficit for another indefinitely. Finish the relaxation
        // first, then separate on the actual fractional point.
        return fractional.isEmpty() && rows * columns > 4 * (rows + columns);
    }

    // Mixed integer rounding for a*x >= d, A = max(a), f = d mod A > 0.
    // Write a = A*q + r using floor division, including negative a.
    // f*q*x + min(r,f)*x >= f*ceil(d/A): terms with r >= f each cover
    // one missing lot. Whatever they cannot cover must be paid in full
    // by the smaller remainders. Keep the original inequality as well.
    private void cover() {
        if (terms != null) {
            var e = takeTerm();
            var a = e.coefficient();
            if (!arithmetic(Math.max(a.bitLength(), largest.bitLength()))) return;
            if (roundedFloor) {
                if (a.signum() > 0) term(e.variable, CheckedAmounts.ceilDiv(a, largest));
            } else if (a.signum() > 0) term(e.variable, a.min(demand));
            else {
                var residue = a.mod(largest);
                var whole = a.subtract(residue).divide(largest);
                term(e.variable, product(whole, demand).add(residue.min(demand)));
            }
        } else {
            cuts++;
            roundedFloor = false;
            track(row);
            phase = Phase.CHOOSE;
        }
    }

    // The dual price comparison already tied. An integral step on
    // a firing or purchase variable fixes an integer count. Use the
    // column degree to estimate work, then keep real counts ahead of
    // slack columns. A residual tie goes to the smaller reduced denominator.
    private boolean prefer(int variable, BigInteger coefficient) {
        boolean left = variable < variables, right = entering < variables;
        int a = incident.get(variable).size, b = incident.get(entering).size;
        if (!fractional.isEmpty() && a != b) return a < b;
        boolean l = left && pivot.rhs.remainder(coefficient).signum() == 0;
        boolean r = right && pivot.rhs.remainder(gain).signum() == 0;
        if (l != r) return l;
        if (a != b) return a < b;
        if (left != right) return left;
        if (!l && !coefficient.equals(gain)) {
            var x = quotient(coefficient, gcd(coefficient, pivot.rhs));
            var y = quotient(gain, gcd(gain, pivot.rhs));
            int cmp = x.compareTo(y);
            if (cmp != 0) return cmp < 0;
        }
        return variable < entering;
    }

    // A pivot touching a few dense shared-resource rows can cost far
    // more than one touching many short rows. Break exact ratio ties by
    // total incident width. Scan each candidate at most once per pivot.
    private void rank() {
        int j = rival.variable;
        for (int n = 0; n < 8; n++) {
            if (candidate != null) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                width += candidate.row.size;
                candidate = candidate.below;
                leftWidth--;
                if (bestWidth >= 0 && width + leftWidth > bestWidth) { rival = null; return; }
            } else if (bestWidth < 0) {
                bestWidth = width;
                width = 0;
                leftWidth = incident.get(j).size;
                candidate = incident.get(j).first;
            } else {
                var q = rival.coefficient();
                int cmp = Long.compare(width, bestWidth);
                if (cmp == 0) cmp = Integer.compare(pivot.rhs.remainder(q).signum() == 0 ? 0 : 1,
                        pivot.rhs.remainder(gain).signum() == 0 ? 0 : 1);
                if (cmp < 0 || cmp == 0 && j < entering) {
                    entering = j;
                    price = cost.coefficient(j);
                    gain = q;
                    bestWidth = width;
                }
                rival = null;
                return;
            }
        }
    }

    /**
     * Gomory mixed-integer cut on a fractional basic count or purchase total.
     * For d*y = b + a*x, q = b mod d and t = -a mod d, the positive
     * residues either reach q going forward, or reach d-q going back.
     * Thus sum(min(t*(d-q), (d-t)*q) * x) >= q*(d-q).
     */
    private void cut() {
        if (terms != null) {
            var e = takeTerm();
            if (!arithmetic(Math.max(e.coefficient().bitLength(), pivot.divisor.bitLength()))) return;
            var t = e.coefficient().negate().mod(pivot.divisor);
            if (t.signum() == 0) return;
            var v = t.multiply(complement).min(pivot.divisor.subtract(t).multiply(demand));
            if (!common.equals(ONE)) common = gcd(common, v);
            term(e.variable, v);
        } else if (row.size == 0) phase = Phase.DONE;
        else {
            cuts++;
            // Each coefficient is congruent to -q*t (mod d). The original
            // equality gives sum(t*x) = q (mod d), so the integral cut
            // slack is a multiple of d, as well as of the common factor.
            // Retaining this stride avoids recursively cutting through
            // lattice points that cannot belong to any integer solution.
            row.divisor = quotient(pivot.divisor, gcd(pivot.divisor, common));
            if (!common.equals(ONE)) {
                row.rhs = quotient(row.rhs, common);
                terms = row.first;
                afterDivide = Phase.CHOOSE;
                phase = Phase.DIVIDE;
            } else { track(row); phase = Phase.CHOOSE; }
        }
    }

    private void check() {
        var objective = basis.get(goal);
        if (objective == null || objective.rhs.compareTo(threshold.multiply(objective.divisor)) <= 0) {
            phase = Phase.DONE;
            return;
        }
        terms = objective.first;
        entering = -1;
        phase = Phase.PRIMAL;
    }

    // Repricing is often highly degenerate: a long sequence of zero moves
    // can densify every resource equation before a single price changes.
    // Use Bland's rule in a sparse order. Freeze each variable's degree at
    // its first comparison, even if it subsequently switches sides of the
    // dictionary. Thus every comparison made is consistent with one fixed
    // total order, common to entering and leaving ties. Repricing starts
    // only after cuts have finished, so the column universe is fixed.
    private int priceDegree(int id) {
        if (priceOrder == null) {
            long bytes = 32L + 4L * basis.size();
            if (budget.tryReserve(bytes)) {
                memory += bytes;
                priceOrder = new int[basis.size()];
            } else priceOrder = new int[0];
        }
        if (priceOrder.length == 0) return 0;
        if (priceOrder[id] == 0) {
            var r = basis.get(id);
            // Both competitors contain the nonzero pivot element.
            priceOrder[id] = r == null ? incident.get(id).size : r.size;
        }
        return priceOrder[id];
    }

    private boolean precedes(int a, int b) {
        int x = priceDegree(a), y = priceDegree(b);
        return x < y || x == y && a < b;
    }

    private void primal() {
        if (terms != null) {
            var e = takeTerm();
            if (e.coefficient().signum() < 0 && (entering < 0 || precedes(e.variable, entering))) entering = e.variable;
        } else if (entering < 0) {
            // No nonnegative value of a nonbasic variable can reduce it.
            attained = true;
            phase = Phase.DONE;
        } else {
            pivot = null;
            candidate = incident.get(entering).first;
            phase = Phase.RATIO;
        }
    }

    private void ratio() {
        if (candidate == null) { startPivot(); return; }
        var r = candidate.row;
        var a = candidate.coefficient();
        candidate = candidate.below;
        if (r.basic < 0) return;
        if (a.signum() >= 0) return;
        if (pivot != null) {
            if (!arithmetic(Math.max(Math.max(r.rhs.bitLength(), pivot.rhs.bitLength()),
                    Math.max(a.bitLength(), gain.bitLength())))) return;
            int c = compareProducts(r.rhs, gain, pivot.rhs, a);
            if (c < 0 || c == 0 && !precedes(r.basic, pivot.basic)) return;
        }
        pivot = r;
        gain = a;
    }

    private void startPivot() {
        if (entering < 0 || pivot == null) {
            if (rational && pivot != null && pivot.rhs.signum() < 0) separator = pivot;
            phase = Phase.DONE;
            return;
        }
        if (pricedSupport > 0 && goal < 0) {
            long degree = incident.get(entering).size;
            // The dual bound already needs purchases in this dictionary.
            // When one elimination costs more coefficient touches than
            // replaying the input matrix and leaves a fractional backlog
            // larger than both pivot supports, prefer the ordinary source
            // and refill searches. This is not a shortage certificate.
            boolean fill = cost.rhs.signum() > 0 && degree * pivot.size > pricedSupport &&
                    fractional.size() > degree + pivot.size;
            if (fill || expensivePivot(degree)) {
                tryExchange = spentOnBill != 0;
                budget.note("stock_balance", (fill ? "priced_fill" : "projected_fill") +
                        "; column=" + degree + "; row=" + pivot.size +
                        "; entries=" + pricedSupport + "; fractional=" + fractional.size());
                phase = Phase.DONE;
                return;
            }
        }
        if (goal < 0) observeDegeneratePivot(entering, pivot.basic);
        untrack(pivot);
        var a = remove(pivot.lookup(entering));
        var d = pivot.divisor;
        pivot.divisor = a.abs();
        leaving = pivot.basic;
        basis.set(leaving, null);
        basis.set(entering, pivot);
        pivot.basic = entering;
        pivots++;
        if (a.signum() < 0) {
            if (insert(pivot, leaving, d.negate())) finishPivot();
        } else {
            // The dual ratio scan saw the old divisor, RHS and every
            // coefficient. Exchanging the divisor and entering coefficient
            // does not change the gcd of the full equality. Reverse the
            // remaining old terms in the next pass over this row, either
            // during reduction or the first substitution.
            pivot.rhs = pivot.rhs.negate();
            pivot.positive = pivot.size - pivot.positive;
            pivot.paidGains = pivot.creditTerms - pivot.paidGains;
            if (!insert(pivot, leaving, d)) return;
            reversing = true;
            if (common.equals(ONE) && incident.get(entering).size > 0) finishPivot();
            else {
                row = pivot;
                divideRow();
            }
        }
    }

    private void divideRow() {
        row.rhs = quotient(row.rhs, common);
        row.divisor = quotient(row.divisor, common);
        afterDivide = Phase.NEXT;
        terms = row.first;
        phase = Phase.DIVIDE;
    }

    private void finishPivot() {
        track(pivot);
        phase = Phase.NEXT;
    }

    private void next() {
        var affected = incident.get(entering);
        if (affected.size == 0) { phase = goal < 0 ? Phase.CHOOSE : Phase.CHECK; return; }
        row = affected.first.row;
        untrack(row);
        var a = remove(affected.first);
        if (!arithmetic(Math.max(Math.max(a.bitLength(), pivot.divisor.bitLength()),
                Math.max(pivot.rhs.bitLength(), Math.max(row.divisor.bitLength(), row.rhs.bitLength()))))) return;
        if (pivot.divisor.equals(ONE)) {
            scale = ONE;
            multiple = a;
        } else {
            var g = gcd(a, pivot.divisor);
            scale = quotient(pivot.divisor, g);
            multiple = g.equals(ONE) ? a : quotient(a, g);
        }
        if (!scale.equals(ONE)) {
            row.rhs = row.rhs.multiply(scale);
            row.divisor = row.divisor.multiply(scale);
        }
        row.rhs = row.rhs.add(product(pivot.rhs, multiple));
        if (!arithmetic(Math.max(row.divisor.bitLength(), row.rhs.bitLength()))) return;
        // Reduction has no effect on a ratio. Avoid another pass through
        // a wide support while the denominator fits in three 32-bit limbs.
        // Larger intermediates still pay for arithmetic and normalization.
        common = row.divisor.bitLength() <= 3 * Integer.SIZE ? ONE : gcd(row.divisor, row.rhs);
        // With no outstanding GCD, the untouched columns need only a
        // common multiplication. Defer it while the integer weight fits
        // and every resulting coefficient remains in the ordinary cost
        // class. Wider entries still take the charged, resumable scan.
        deferredScale = common.equals(ONE) && !scale.equals(ONE) && row.size > 0 &&
                scale.bitLength() <= 31 && row.bits <= 128 - scale.bitLength() &&
                row.weight <= Integer.MAX_VALUE / scale.intValue();
        if (deferredScale) row.weight *= scale.intValue();
        if (!scale.equals(ONE) && row.bits <= 128) row.bits += scale.bitLength();
        terms = pivot.first;
        unscaled = row.size;
        phase = Phase.ADD;
    }

    static int compareProducts(BigInteger a, BigInteger b, BigInteger c, BigInteger d) {
        if (a.signum() == 0 || b.signum() == 0) return -c.signum() * d.signum();
        if (c.signum() == 0 || d.signum() == 0) return a.signum() * b.signum();
        if (a.bitLength() <= 62 - b.bitLength() && c.bitLength() <= 62 - d.bitLength())
            return Long.compare(a.longValue() * b.longValue(), c.longValue() * d.longValue());
        if (longOperands(a, b, c, d)) {
            long x = a.longValue(), y = b.longValue(), u = c.longValue(), v = d.longValue();
            int cmp = Long.compare(Math.multiplyHigh(x, y), Math.multiplyHigh(u, v));
            return cmp != 0 ? cmp : Long.compareUnsigned(x * y, u * v);
        }
        return a.multiply(b).compareTo(c.multiply(d));
    }

    private static boolean longOperands(BigInteger a, BigInteger b, BigInteger c, BigInteger d) {
        return (a.bitLength() | b.bitLength() | c.bitLength() | d.bitLength()) < Long.SIZE;
    }

    // bitLength omits the sign bit, so the magnitude of a negative
    // operand can reach 2^bitLength. Leave one more bit for addition.
    static BigInteger combine(BigInteger a, BigInteger b, BigInteger c, BigInteger d) {
        if (a.bitLength() <= 61 - b.bitLength() && c.bitLength() <= 61 - d.bitLength())
            return valueOf(a.longValue() * b.longValue() + c.longValue() * d.longValue());
        // Even if both products overflow signed long, they can cancel.
        // Sign extension of the exact low limb is necessary and sufficient.
        if (longOperands(a, b, c, d)) {
            long x = a.longValue(), y = b.longValue(), u = c.longValue(), v = d.longValue();
            long left = x * y, low = left + u * v;
            int carry = Long.compareUnsigned(low, left) < 0 ? 1 : 0;
            long high = Math.multiplyHigh(x, y) + Math.multiplyHigh(u, v) + carry;
            if (high == (low >> 63)) return valueOf(low);
        }
        return product(a, b).add(product(c, d));
    }

    // Substitution usually produces another multiple of the current
    // row content. For wide entries do one Euclidean step up front:
    // gcd(g, a) = gcd(g, a % g). A zero remainder settles it immediately.
    static BigInteger content(BigInteger g, BigInteger a) {
        if (g.bitLength() > 63 && a.bitLength() > g.bitLength()) {
            a = a.remainder(g);
            if (a.signum() == 0) return g;
        }
        return gcd(g, a);
    }

    private void add() {
        if (terms == null) {
            if (reversing) {
                pivot.weight = 1;
                reversing = false;
            }
            if (deferredScale || common.equals(ONE) && scale.equals(ONE)) { track(row); phase = Phase.NEXT; }
            else {
                terms = row.first;
                phase = Phase.SCALE;
            }
            return;
        }
        var t = takeTerm();
        int k = t.variable;
        var prior = row.lookup(k);
        var x = t.coefficient();
        if (reversing) {
            if (k != leaving) t.value = x = x.negate();
            t.weight = 1;
            if (t == pivot.first) pivot.bits = 0;
            pivot.bits = Math.max(pivot.bits,x.bitLength());
        }
        var old = prior == null ? null : deferredScale ? prior.value : prior.coefficient();
        if (!arithmetic(Math.max(Math.max(x.bitLength(), multiple.bitLength()),
                Math.max(scale.bitLength(), old == null ? 0 : old.bitLength())))) return;
        BigInteger result;
        if (prior == null) result = product(x, multiple);
        else {
            // Fuse any outstanding row scale into this multiply-add.
            if (deferredScale) {
                int factor = row.weight / prior.weight;
                if (x.bitLength() <= 61 - multiple.bitLength() &&
                        old.bitLength() < 30 + Integer.numberOfLeadingZeros(factor))
                    result = valueOf(x.longValue() * multiple.longValue() + old.longValue() * factor);
                else result = combine(x, multiple, old, valueOf(factor));
            } else result = combine(x, multiple, old, scale);
            prior.weight = row.weight;
            unscaled--;
        }
        if (result.signum() == 0) {
            remove(prior);
        } else {
            if (!common.equals(ONE)) common = content(common, result);
            if (old == null) insertNew(row, k, result);
            else {
                if (old.signum() != result.signum()) {
                    row.positive += result.signum();
                    if (incident.get(k).credit) row.paidGains += result.signum();
                }
                prior.value = result;
                row.bits = Math.max(row.bits, result.bitLength());
                if (unscaled != 0 && (!scale.equals(ONE) || !common.equals(ONE))) row.moveToTail(prior);
                if (result.bitLength() > 256) reserve(result.bitLength() >>> 3);
            }
        }
    }

    private void scale() {
        // ADD has already handled the intersection and all new terms.
        // Stop at the last untouched original coefficient, or as soon as
        // neither rescaling nor GCD reduction can change this row.
        if (unscaled > 0 && (!scale.equals(ONE) || !common.equals(ONE))) {
            var t = takeTerm();
            unscaled--;
            var v = t.coefficient();
            if (!arithmetic(Math.max(v.bitLength(), scale.bitLength()))) return;
            if (!scale.equals(ONE)) {
                v = v.multiply(scale);
                t.value = v;
                if (v.bitLength() > 256) reserve(v.bitLength() >>> 3);
            }
            if (!common.equals(ONE)) common = content(common, v);
        } else if (!common.equals(ONE)) divideRow();
        else { track(row); phase = Phase.NEXT; }
    }

    private void divide() {
        if (terms != null) {
            var t = takeTerm();
            var a = t.coefficient();
            if (!arithmetic(Math.max(common.bitLength(), a.bitLength()))) return;
            if (reversing && t.variable != leaving) a = a.negate();
            t.value = common.equals(ONE) ? a : quotient(a, common);
            t.weight = 1;
            if (t == row.first) row.bits = 0;
            row.bits = Math.max(row.bits, t.value.bitLength());
        } else {
            row.weight = 1;
            reversing = false;
            if (afterDivide == Phase.NORMALIZE) initial(row);
            else track(row);
            phase = afterDivide;
        }
    }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
    }
}
