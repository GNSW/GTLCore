// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * A cheaper bill on the face of a known execution. A stock row drawn
 * equally by two operations can be parameterized as (x, capacity - x).
 * Reassign those operations, including unused siblings. Fix every other
 * count. A terminal scout can also propose full lots of a shared raw
 * input. Unused capacity may safely result in extra output on a trial.
 * Original balance checks and physical replay remain mandatory.
 */
final class CountSplitRepair<K> implements AutoCloseable {
    private final List<BalancedFlow.Material<K>> rows;
    private final BigInteger[] count, slack;
    private RecipeCountModel<K> root, terminal;
    private Set<K> payable;
    // Index of an input whose common output would exceed this stock
    // split. This controls the proposal, never a solver conclusion.
    private int forced = -1;
    private boolean trimmed, stockOnly, deferred;
    private final PlanningBudget budget;
    private final int[] column;
    private final ArrayList<Group> groups = new ArrayList<>();
    private final ArrayList<Band> bands = new ArrayList<>();
    private long memory;
    private enum Stage { PAIRS, PRICE, BANDS, ROUND, MOVE, EXCHANGE, TRADE, LIFT, DONE }
    private Stage stage = Stage.PAIRS;
    private int cursor, paid, best = -1, inc, dec, source;
    private int[] order;
    private double[] scratch;
    private int[] touched;
    private double score, lowest;
    private boolean solved, canDropA = true, canDropB = true;

    private static final class Group {
        final int a, b;
        final boolean shortfall;
        boolean needed;
        long total, required;
        long leftLimit = Long.MAX_VALUE, rightLimit = Long.MAX_VALUE;

        long high() { return Math.min(total, leftLimit); }
        long low() { return Math.max(0, total - rightLimit); }
        double x, weight;

        Group(int a, int b, long total, boolean shortfall) {
            this.a = a;
            this.b = b;
            this.total = total;
            this.shortfall = shortfall;
        }
    }

    private static final class Band {
        final double[] change;
        final double scale, debitA, debitB;
        double balance;
        Band(double[] change, double balance, double norm, double debitA, double debitB) {
            this.change = change;
            this.balance = balance;
            scale = 1 / norm;
            this.debitA = debitA;
            this.debitB = debitB;
        }
    }

    static <K> CountSplitRepair<K> open(List<BalancedFlow.Material<K>> rows, BigInteger[] count,
                                         BigInteger[] slack, PlanningBudget budget) {
        // Include room to restore the expanded reverse firing order.
        long bytes = 1536L + 160L * count.length;
        if (!budget.tryReserveSpare(bytes)) return null;
        return new CountSplitRepair<>(rows, count, slack, budget, bytes);
    }

    // Try the terminal projection on actual stock before dropping every
    // purchased-material row. At most one raw input may need an import.
    static <K> CountSplitRepair<K> propose(RecipeCountModel<K> root, RecipeCountModel<K> terminal,
                                            Set<K> payable, BigInteger[] lower, PlanningBudget budget) {
        int relaxations = root.rowKeys.size() - terminal.rowKeys.size();
        if (relaxations < 2 || relaxations > lower.length / 2) return null;
        var p = CountSplitRepair.<K>open(List.of(), lower, null, budget);
        if (p != null) { p.root = root; p.terminal = terminal; p.payable = payable; }
        return p;
    }

    private void source(int i) {
        var key = root.rowKeys.get(i);
        var row = root.constraints.get(i);
        if (row.terms().size() != 2 || row.upper().signum() < 0) return;
        int first = -1;
        long batch = 0;
        for (var entry : row.terms().entrySet()) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            int j = entry.getKey();
            if (column[j] != 0 || count[j].signum() != 0 || entry.getValue().signum() <= 0) return;
            var slots = root.recipes.get(j).slots();
            if (slots.size() != 1 || slots.get(0).reusable() || slots.get(0).configuration() ||
                    !key.equals(slots.get(0).key()) ||
                    entry.getValue().bitLength() > 63 || entry.getValue().longValue() != slots.get(0).amount()) return;
            if (first < 0) {
                first = j;
                batch = slots.get(0).amount();
            } else {
                if (slots.get(0).amount() != batch) return;
                var capacity = row.upper();
                if (batch != 1) {
                    // An extra firing of a batch may debit more than one
                    // unit. Try this face with existing whole lots only.
                    budget.operation(PlanningBudget.Operation.INTEGER, capacity.bitLength());
                    capacity = capacity.divide(entry.getValue());
                    stockOnly = true;
                }
                if (capacity.bitLength() > 52) return;
                groups.add(new Group(first, j, capacity.longValueExact(), true));
                column[first] = groups.size();
                column[j] = -groups.size();
                paid++;
            }
        }
    }

    private CountSplitRepair(List<BalancedFlow.Material<K>> rows, BigInteger[] count,
                             BigInteger[] slack, PlanningBudget budget, long bytes) {
        this.rows = rows;
        this.count = count;
        this.slack = slack;
        this.budget = budget;
        memory = bytes;
        column = new int[count.length];
    }

    boolean step() {
        budget.check();
        switch (stage) {
            case PAIRS -> pair();
            case PRICE -> price();
            case BANDS -> band();
            case ROUND -> round();
            case MOVE -> single();
            case EXCHANGE -> exchange();
            case TRADE -> trade.step();
            case LIFT -> lift();
            case DONE -> {}
        }
        return stage == Stage.DONE;
    }

    void afterTrim() { trimmed = true; }

    private Map<K, Long> stock;
    private int sale;

    // Nominate an inventory split before a dense balance dictionary is
    // built. Only exact balance, credit proofs and physical replay can
    // promote it. An unused or declined proposal changes no row.
    static <K> CountSplitRepair<K> stock(List<BalancedFlow.Material<K>> rows, Map<K, Long> stock,
                                        int columns, BigInteger amount, PlanningBudget budget) {
        var target = rows.get(0);
        if (target.terms.size() != 1) return null;
        var term = target.terms.entrySet().iterator().next();
        if (term.getValue().signum() <= 0) return null;
        long bytes = 1216L + 112L * columns + 104L * rows.size();
        budget.wordOperations(2, columns);
        budget.wordOperations(0, rows.size());
        if (!budget.tryReserveSpare(bytes)) return null;
        var y = new BigInteger[columns];
        Arrays.fill(y, BigInteger.ZERO);
        var p = new CountSplitRepair<K>(rows, y, new BigInteger[rows.size()], budget, bytes);
        p.stock = stock;
        p.sale = term.getKey();
        p.count[p.sale] = CheckedAmounts.ceilDiv(amount, term.getValue());
        p.slack[0] = amount.negate();
        return p;
    }

    private void lot(int i) {
        var row = rows.get(i);
        if (row.perPush || row.key == null) { stage = Stage.DONE; return; }
        var held = row.raw ? row.available(stock) : i == 0 ? slack[0] : BigInteger.ZERO;
        var fixed = row.terms.get(sale);
        if (fixed != null) held = held.add(fixed.multiply(count[sale]));
        budget.wordOperations(4, 2);
        slack[i] = held;
        if (!row.raw) return;
        if (row.terms.size() != 2 || held.signum() < 0) { stage = Stage.DONE; return; }
        var items = row.terms.entrySet().iterator();
        var first = items.next();
        var other = items.next();
        int a = first.getKey(), b = other.getKey();
        if (first.getValue().signum() >= 0 || !first.getValue().equals(other.getValue()) ||
                a == sale || b == sale || column[a] != 0 || column[b] != 0) { stage = Stage.DONE; return; }
        var lots = held.divide(first.getValue().negate());
        if (lots.bitLength() > 52) { stage = Stage.DONE; return; }
        groups.add(new Group(a, b, lots.longValue(), false));
        column[a] = groups.size();
        column[b] = -groups.size();
    }

    boolean lifting() { return stage == Stage.LIFT; }
    BigInteger[] point() { return solved ? count : null; }

    private void pair() {
        if (cursor == (root == null ? rows.size() : root.rowKeys.size())) {
            cursor = 0;
            if (stock != null) {
                stage = groups.size() * 2 + 1 == count.length ? Stage.PRICE : Stage.DONE;
                return;
            }
            if (root != null && paid != root.rowKeys.size() - terminal.rowKeys.size()) {
                stage = Stage.DONE;
                return;
            }
            stage = paid == 0 || trimmed && paid <= 1 ? Stage.DONE : Stage.PRICE;
            return;
        }
        int i = cursor++;
        if (stock != null) { lot(i); return; }
        if (root != null) {
            if (payable.contains(root.rowKeys.get(i))) {
                int n = groups.size();
                source(i);
                if (n == groups.size()) stage = Stage.DONE;
            }
            return;
        }
        var row = rows.get(i);
        if (row.terms.size() < 2 || row.key == null || row.perPush) return;
        // A returned lot can leave a zero term. Count nonzero debits, not
        // stored entries. Reachability and returns remain replay obligations.
        int a = -1, b = -1;
        BigInteger cost = null;
        for (var entry : row.terms.entrySet()) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            var value = entry.getValue();
            if (value.signum() == 0) continue;
            int j = entry.getKey();
            if (column[j] != 0 || value.signum() > 0 || b >= 0) return;
            if (a < 0) {
                cost = value;
                a = j;
            } else if (value.equals(cost)) b = j;
            else return;
        }
        if (b < 0) return;
        var uses = count[a].add(count[b]);
        boolean owes = slack[i].signum() < 0;
        int lots = 0;
        if (owes) {
            if (!row.raw) return;
            var billed = CheckedAmounts.ceilDiv(slack[i].negate(), cost.negate());
            uses = uses.subtract(billed);
            // Opening one lot is an improvement even on a single raw
            // material if the verified order needed multiple lots.
            lots = billed.equals(BigInteger.ONE) ? 1 : 2;
        }
        if (uses.signum() < 0 || uses.bitLength() > 52 || !owes && uses.signum() == 0) return;
        groups.add(new Group(a, b, uses.longValue(), owes));
        column[a] = groups.size();
        column[b] = -groups.size();
        paid += lots;
    }

    // Only spend the full raw stock if some required output can only come
    // from this pair at a common rate. Otherwise a small order could drain
    // a large inventory. The lower point need not be complete; this filter
    // is never used for pruning or for a negative conclusion.
    private void demand(ExactLinearProgram.Constraint row) {
        int first = 0;
        BigInteger rate = null, rest = row.upper();
        boolean paired = false;
        for (var e : row.terms().entrySet()) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            int j = e.getKey();
            BigInteger v = e.getValue();
            if (v.signum() > 0) {
                if (count[j].signum() > 0) {
                    budget.operation(PlanningBudget.Operation.INTEGER,
                            Math.max(rest.bitLength(), count[j].bitLength() + v.bitLength()));
                    rest = rest.subtract(v.multiply(count[j]));
                }
            } else if (v.signum() < 0) {
                int id = column[j];
                if (id == 0 || paired) return;
                if (first == 0) { first = id; rate = v; }
                else if (id == -first && v.equals(rate)) paired = true;
                else return;
            }
        }
        if (paired) {
            var g = groups.get(Math.abs(first) - 1);
            budget.operation(PlanningBudget.Operation.INTEGER, Math.max(rest.bitLength(), rate.bitLength() + 52));
            var full = rate.multiply(BigInteger.valueOf(g.total));
            if (rest.compareTo(full.subtract(rate)) < 0) g.needed = true;
            if (rest.compareTo(full) < 0) {
                int group = Math.abs(first) - 1;
                if (forced >= 0 && forced != group) stage = Stage.DONE;
                forced = group;
            }
        }
    }

    // A part supplied only by two siblings fixes a minimum combined
    // count, even if their raw is short. Start at this floor. Trying
    // extra lots for other products remains the ordinary flow's job.
    private void part(int i) {
        var terms = rows.get(i).terms;
        if (terms.size() != 3 || slack[i].signum() >= 0 || !terms.containsKey(sale)) return;
        budget.wordOperations(4, 4);
        int id = 0;
        BigInteger rate = null;
        for (var e : terms.entrySet()) {
            if (e.getKey() == sale) continue;
            int u = column[e.getKey()];
            if (u == 0 || e.getValue().signum() <= 0) return;
            if (id == 0) {
                id = u;
                rate = e.getValue();
            } else if (id != -u || !rate.equals(e.getValue())) return;
        }
        var g = groups.get(Math.abs(id) - 1);
        var needed = CheckedAmounts.ceilDiv(slack[i].negate(), rate);
        if (needed.bitLength() > 52) { stage = Stage.DONE; return; }
        g.required = Math.max(g.required, needed.longValue());
    }

    // One additional lot of a previously paid input can open several
    // intervals at once. Prefer a large product of output lot sizes.
    private void price() {
        if (stock != null && cursor < rows.size()) { part(cursor++); return; }
        if (paid > 1 && !stockOnly && cursor < (root == null ? rows.size() : terminal.constraints.size())) {
            int i = cursor++;
            if (root != null) demand(terminal.constraints.get(i));
            var items = root == null ? rows.get(i).terms : terminal.constraints.get(i).terms();
            budget.wordOperations(1, items.size());
            for (var e : items.entrySet()) {
                int id = column[e.getKey()];
                int sign = e.getValue().signum();
                if (id != 0 && (root == null ? sign > 0 : sign < 0)) {
                    var group = groups.get(Math.abs(id) - 1);
                    if (group.shortfall) {
                        group.weight += Math.log1p(Math.abs(e.getValue().doubleValue()));
                        budget.wordOperations(8, 1);
                    }
                }
            }
            return;
        }
        int n = groups.size();
        budget.wordOperations(4 * n, n);
        order = new int[n];
        scratch = new double[n];
        touched = new int[n];
        var random = new SplittableRandom(n);
        for (int j = 0; j < n; j++) {
            var g = groups.get(j);
            if (g.required > 0) g.total = g.required;
            // Missing evidence of saturation is not a reason to skip a
            // stock trial. It does not justify buying stock either.
            if (root != null && !g.needed) stockOnly = true;
            if (g.shortfall && (best < 0 || g.weight > groups.get(best).weight)) best = j;
            int k = random.nextInt(j + 1);
            order[j] = order[k];
            order[k] = j;
        }
        // On a verified one-lot bill, try discharging that last lot.
        // The existing paid point remains owned by CountSupplySearch.
        if (forced >= 0) best = forced;
        if (stockOnly && forced >= 0) { stage = Stage.DONE; return; }
        if (paid > 1 && !stockOnly) groups.get(best).total++;
        for (var g : groups) {
            g.x = .5 * g.total;
            if (stockOnly) g.leftLimit = g.rightLimit = 0;
        }
        cursor = 0;
        stage = Stage.BANDS;
    }

    // No one supplier needs more firings than it would take that
    // supplier alone to cover its largest remaining delivery. This is
    // only a preference for the saturated proposal, never a root bound.
    private void useful(ExactLinearProgram.Constraint row) {
        var need = row.upper().negate();
        for (var e : row.terms().entrySet()) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            int j = e.getKey();
            if (column[j] != 0) {
                if (e.getValue().signum() > 0) { stage = Stage.DONE; return; }
            } else if (count[j].signum() > 0) {
                budget.operation(PlanningBudget.Operation.INTEGER,
                        Math.max(need.bitLength(), count[j].bitLength() + e.getValue().bitLength()));
                need = need.add(e.getValue().multiply(count[j]));
            }
        }
        if (need.signum() <= 0) return;
        for (var e : row.terms().entrySet()) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            int id = column[e.getKey()];
            if (id == 0 || e.getValue().signum() >= 0) continue;
            var g = groups.get(Math.abs(id) - 1);
            long previous = id > 0 ? g.leftLimit : g.rightLimit;
            if (previous >= g.total) continue;
            budget.operation(PlanningBudget.Operation.INTEGER, Math.max(need.bitLength(), e.getValue().bitLength()));
            var value = CheckedAmounts.ceilDiv(need, e.getValue().negate());
            long cap = value.bitLength() > 52 ? g.total : Math.min(g.total, value.longValue());
            if (id > 0) g.leftLimit = Math.max(previous, cap);
            else g.rightLimit = Math.max(previous, cap);
        }
    }

    // For row r, a unit transferred from b to a changes its balance by
    // A[r,a] - A[r,b]. Center first. Opposing rows become a two-sided
    // interval without discovering the pairs or generating a product.
    private void band() {
        if (cursor == (root == null ? rows.size() : terminal.constraints.size())) {
            cursor = 0;
            // Only exact material replay accepts a free proposal. A positive
            // aggregate reserve at raw capacity suggests slack, even when the
            // split had to open one artificial lot to test its coverage.
            if (root != null && !stockOnly && forced < 0 && paid > 1 && canDropA && canDropB) {
                budget.wordOperations(4 * bands.size(), bands.size());
                double margin = 0;
                for (var r : bands) margin += r.balance - .5 * (r.debitA + r.debitB);
                if (margin > 0) {
                    var g = groups.get(best);
                    g.total--;
                    g.x -= .5;
                    budget.wordOperations(3 * bands.size(), bands.size());
                    for (var r : bands) r.balance -= .5 * (r.debitA + r.debitB);
                    stockOnly = deferred = true;
                }
            }
            if (stock != null) rank();
            stage = Stage.ROUND;
            return;
        }
        int i = cursor++;
        // Raw capacity is already represented in the split. Recheck
        // the actual cost against unrounded stock after the lift.
        if (stock != null && rows.get(i).raw) return;
        if (stockOnly) {
            useful(terminal.constraints.get(i));
            if (stage == Stage.DONE) return;
        }
        var items = root == null ? rows.get(i).terms : terminal.constraints.get(i).terms();
        // The count model uses positive debits, the balance model negative ones.
        double balance = root != null ? terminal.constraints.get(i).upper().doubleValue() :
                rows.get(i).raw ? Math.max(0, slack[i].doubleValue()) : slack[i].doubleValue();
        int used = 0, terms = items.size();
        double debitA = 0, debitB = 0;
        budget.wordOperations(4 * terms, terms);
        for (var e : items.entrySet()) {
            int j = e.getKey(), id = column[j];
            double a = e.getValue().doubleValue();
            if (root != null) {
                a = -a;
                if (id == 0) balance += count[j].doubleValue() * a;
            }
            if (id == 0 || a == 0) continue;
            int c = Math.abs(id) - 1;
            if (c == best) {
                if (id > 0) debitA = a;
                else debitB = a;
            }
            // At most two nonzero terms can touch each pair.
            if (scratch[c] == 0) touched[used++] = c;
            scratch[c] += id > 0 ? a : -a;
            balance += (groups.get(c).x - count[j].doubleValue()) * a;
        }
        budget.wordOperations(3 * used, 2 * used);
        double norm = 0, radius = 0;
        for (int j = 0; j < used; j++) {
            int c = touched[j];
            double a = scratch[c];
            norm += a * a;
            radius += Math.abs(a) * groups.get(c).x;
        }
        if (!Double.isFinite(norm) || !Double.isFinite(balance) || norm == 0 && balance < 0) {
            stage = Stage.DONE;
        } else if (balance < radius) {
            long bytes = 128L + 8L * groups.size();
            if (!budget.tryReserveSpare(bytes)) { stage = Stage.DONE; return; }
            memory += bytes;
            budget.wordOperations(0, groups.size());
            if (stock != null) {
                budget.wordOperations(3 * used, 2 * used);
                for (int j = 0; j < used; j++) {
                    int c = touched[j];
                    groups.get(c).weight += scratch[c] * scratch[c] * (1 / norm);
                }
            }
            bands.add(new Band(scratch.clone(), balance, norm, debitA, debitB));
        } else {
            // Bound the slack after the worst split of a skipped row.
            canDropA &= balance - radius >= debitA;
            canDropB &= balance - radius >= debitB;
        }
        for (int j = 0; j < used; j++) scratch[touched[j]] = 0;
    }

    // Round the high-impact lots first. A smaller lot can then absorb
    // their rounding error. Preserve the original order on ties.
    private void rank() {
        int n = order.length;
        long bytes = 128L + 48L * n;
        if (!budget.tryReserveSpare(bytes)) return;
        memory += bytes;
        int width = Integer.SIZE - Integer.numberOfLeadingZeros(n);
        budget.wordOperations(4 * n, 4 * n);
        var ranking = new Integer[n];
        for (int i = 0; i < n; i++) ranking[i] = order[i];
        for (int i = 0; i < width; i++) budget.wordOperations(2 * n, 2 * n);
        Arrays.sort(ranking, (a, b) -> Double.compare(groups.get(b).weight, groups.get(a).weight));
        for (int i = 0; i < n; i++) order[i] = ranking[i];
        memory -= bytes;
        budget.release(bytes);
    }

    // Nearest bounded integer in the current one-dimensional least squares
    // problem. Every assignment includes the discrepancy of earlier ones.
    private void round() {
        int i = order[cursor++];
        var g = groups.get(i);
        // If even two independent upper estimates cannot absorb the
        // stock, a saturated split would necessarily waste input.
        if (g.low() > g.high()) { stage = Stage.DONE; return; }
        double d = 0, norm = 0;
        budget.wordOperations(8 * bands.size() + 3, 2 * bands.size());
        for (var r : bands) {
            double a = r.change[i] * r.scale;
            d += a * r.balance;
            norm += a * r.change[i];
        }
        // A post-trim proposal shares its service window with physical
        // replay. Prefer one active supplier per pair to keep the word short.
        long x = trimmed ? (d > 0 ? 0 : g.total) :
                Math.max(g.low(), Math.min(g.high(), Math.round(g.x - (norm > 0 ? d / norm : 0))));
        for (var r : bands) r.balance += (x - g.x) * r.change[i];
        g.x = x;
        if (cursor == order.length) {
            begin();
            // Compare the weighted deficit with a unit in root-mean-square
            // supplier rates. Prefer the ordinary single-move scan near completion.
            if (stage == Stage.MOVE && stock != null && score * groups.size() > 1 && beginTrade(true)) {
                trade.remaining = groups.size();
                stage = Stage.TRADE;
            }
        }
    }

    private void begin() {
        cursor = 0;
        inc = dec = -1;
        lowest = score = loss(-1, -1, Double.POSITIVE_INFINITY);
        if (score != 0) {
            if (trimmed) stage = cover() ? Stage.LIFT : Stage.DONE;
            else stage = Stage.MOVE;
            return;
        }
        if (stock != null || paid == 1 || stockOnly) { stage = Stage.LIFT; return; }
        // The opened lot may itself have become redundant. A free
        // proposal still goes through the same exact physical replay.
        var g = groups.get(best);
        budget.wordOperations(2 * bands.size(), bands.size());
        for (var r : bands) {
            canDropA &= r.balance >= r.debitA;
            canDropB &= r.balance >= r.debitB;
        }
        if (canDropA && g.x > 0) { g.x--; g.total--; }
        else if (canDropB && g.x < g.total) g.total--;
        stage = Stage.LIFT;
    }

    private double loss(int up, int down, double limit) {
        double value = 0;
        int visits = 0;
        for (var r : bands) {
            visits++;
            double a = r.balance;
            if (up >= 0) a += r.change[up];
            if (down >= 0) a -= r.change[down];
            if (a < 0) value += a * a * r.scale;
            if (value >= limit) break;
        }
        budget.wordOperations(5 * visits + 1, visits * 2);
        return value;
    }

    private void tryMove(int up, int down) {
        double v = loss(up, down, lowest);
        if (v < lowest && (v == 0 || lowest - v > Math.ulp(score))) {
            lowest = v;
            inc = up;
            dec = down;
        }
    }

    private void single() {
        int i = order[cursor++];
        var g = groups.get(i);
        if (g.x < g.high()) tryMove(i, -1);
        if (g.x > g.low()) tryMove(-1, i);
        if (cursor == order.length) {
            if (lowest < score) apply();
            else if (root != null && !deferred && cover()) stage = Stage.LIFT;
            else if (stock != null && beginTrade(false)) stage = Stage.TRADE;
            else { cursor = source = 0; stage = Stage.EXCHANGE; }
        }
    }

    // Cover the residual through the already charged input (strictly
    // below its trimmed cost) or the proposed terminal import.
    // If the two consumers supply disjoint products, the largest
    // uncovered lot count on each side suffices for this fixed split.
    // Otherwise prefer the higher output. Keep this a proposal only.
    private boolean cover() {
        if (root != null && !deferred && forced != best) return false;
        var g = groups.get(best);
        // The deferred trial may restore just the single priced unit.
        long ceiling = deferred ? g.total + 2 : 1L << 52;
        if (trimmed) {
            budget.operation(PlanningBudget.Operation.INTEGER,
                    Math.max(count[g.a].bitLength(), count[g.b].bitLength()));
            var old = count[g.a].add(count[g.b]);
            if (old.bitLength() > 52) return false;
            ceiling = old.longValue();
        }
        if (g.total + 1 >= ceiling) return false;
        budget.wordOperations(6 * bands.size(), 3 * bands.size());
        double a = 0, b = 0;
        for (var r : bands) {
            if (r.debitA < 0 || r.debitB < 0) return false;
            if (r.balance >= 0) continue;
            if (r.debitA > 0 && r.debitA >= r.debitB)
                a = Math.max(a, Math.ceil(-r.balance / r.debitA));
            else if (r.debitB > 0)
                b = Math.max(b, Math.ceil(-r.balance / r.debitB));
            else return false;
        }
        if (!(a + b > 0 && a + b < ceiling - g.total)) return false;
        g.x += a;
        g.total += (long) (a + b);
        cursor = 0;
        return true;
    }

    private void exchange() {
        int i = order[source];
        var g = groups.get(i);
        if (g.x < g.high()) {
            int j = order[cursor++];
            if (j != i && groups.get(j).x > groups.get(j).low()) tryMove(i, j);
            if (cursor < order.length) return;
        }
        if (lowest < score) apply();
        else if (++source == order.length) stage = deferred && cover() ? Stage.LIFT : Stage.DONE;
        else cursor = 0;
    }

    private void apply() {
        budget.wordOperations(2 * bands.size(), 2 * bands.size());
        if (inc >= 0) groups.get(inc).x++;
        if (dec >= 0) groups.get(dec).x--;
        for (var r : bands) {
            if (inc >= 0) r.balance += r.change[inc];
            if (dec >= 0) r.balance -= r.change[dec];
        }
        begin();
    }

    private Trade trade;

    // Two transfers can cancel a shortage created by another two, even
    // when no individual transfer improves it. Index pairs of one-lot
    // transfers by their combined product change. The index is lossy,
    // so a miss says nothing about feasibility.
    private boolean beginTrade(boolean probe) {
        int n = groups.size();
        // The exchange index targets exact deliveries. For net
        // slack the usual two-column descent can trade it directly.
        double surplus = 0;
        budget.wordOperations(bands.size(), bands.size());
        for (var b : bands) surplus += b.balance;
        if (surplus != 0) return false;
        long moves = 2L * n + 1;
        if (moves > Integer.MAX_VALUE) return false;
        long slots = Math.min(budget.remainingWork(), moves * moves);
        if (slots < moves) return false;
        int length = Integer.highestOneBit((int) Math.min(slots, Integer.MAX_VALUE));
        // Head zero needs a table linear in the signed move count.
        int start = probe ? (int) Math.min(length, 2L * Integer.highestOneBit((int) moves)) : length;
        long bytes = 768L + 32L * n + 8L * start;
        if (!budget.tryReserveSpare(bytes)) return false;
        memory += bytes;
        trade = new Trade(length, start);
        return true;
    }

    private final class Trade {
        final int[] gain = new int[groups.size()];
        final int[] moves = new int[2 * groups.size() + 1];
        final int limit;
        boolean changed;
        long[] pairs;
        final SplittableRandom weights = new SplittableRandom(0);
        int product, eligible = 1, head, next, goal;
        final SplittableRandom offers = new SplittableRandom(0);
        int remaining;

        Trade(int length, int start) {
            this.limit = length;
            budget.wordOperations(1, start);
            pairs = new long[start];
        }

        void rebase() {
            // Preserve the original order. Rebuild only after a change, using
            // the same column keys. The upper triangle including the diagonal
            // contains at most k(k+1)/2 index entries for k legal moves.
            if (changed) eligibleMoves();
            long slots = eligible * (eligible + 1L) / 2;
            int length = slots >= limit ? limit : (int) Long.highestOneBit(2 * slots - 1);
            budget.wordOperations(6, 0);
            if (length > pairs.length && budget.tryReserveSpare(8L * length)) {
                memory += 8L * length;
                budget.wordOperations(1, length);
                long bytes = 8L * pairs.length;
                pairs = new long[length];
                budget.release(bytes);
                memory -= bytes;
            } else {
                if (!changed) return;
                budget.wordOperations(1, pairs.length);
                Arrays.fill(pairs, 0L);
            }
            head = next = 0;
        }

        int code(int id) {
            if (id == 0) return 0;
            return id > 0 ? gain[id - 1] : -gain[-id - 1];
        }

        // Use wrapping arithmetic for the cache key only. All the band
        // inequalities are tested again before lifting a nomination.
        void index(Band band) {
            int weight = weights.nextInt() | 1;
            budget.wordOperations(3 * gain.length + 5, gain.length);
            goal -= weight * (int) (long) band.balance;
            for (int i = 0; i < gain.length; i++) gain[i] += weight * (int) (long) band.change[i];
            if (product == bands.size()) eligibleMoves();
        }

        void eligibleMoves() {
            head = next = 0;
            eligible = 1;
            budget.wordOperations(4 * gain.length, gain.length);
            for (int i = 0; i < gain.length; i++) {
                var g = groups.get(i);
                if (g.x < g.high()) moves[eligible++] = i + 1;
                if (g.x > g.low()) moves[eligible++] = -i - 1;
            }
        }

        // Before indexing, reassign one or two available batches towards the
        // largest weighted deficit. Keep a change only if all rows together
        // improve. Neither a miss nor a local score establishes feasibility.
        void reroute() {
            remaining--;
            // A full scan for every source would be quadratic before
            // the exchange index even opens. Sample about sqrt(n) instead.
            int sample = 1 + (int) Math.sqrt(groups.size());
            budget.wordOperations(8 + 14 * sample, 4 + 7 * sample);
            budget.wordOperations(3 * bands.size(), 2 * bands.size());
            var port = bands.get(0);
            for (var r : bands)
                if (r.balance * r.scale < port.balance * port.scale) port = r;
            if (port.balance >= 0) return;
            int a = 0, b = 0;
            double most = 0, least = Double.POSITIVE_INFINITY;
            for (int t = 0; t < sample; t++) {
                int i = offers.nextInt(groups.size());
                var g = groups.get(i);
                double q = port.change[i];
                if (q == 0) continue;
                int plus = q > 0 ? i + 1 : -i - 1;
                if (Math.abs(q) > most && (q > 0 ? g.x < g.high() : g.x > g.low())) {
                    a = plus;
                    most = Math.abs(q);
                }
                if (Math.abs(q) < least && (q > 0 ? g.x > g.low() : g.x < g.high())) {
                    b = -plus;
                    least = Math.abs(q);
                }
            }
            if (a == 0) return;
            if (least >= most) b = 0; // Also excludes two moves of the same group.
            double loss = 0;
            int visits = 0;
            for (var r : bands) {
                double v = r.balance + change(r, a) + change(r, b);
                if (v < 0) loss += v * v * r.scale;
                visits++;
                if (loss >= score) break;
            }
            budget.wordOperations(8 * visits, 4 * visits);
            if (!(loss < score)) return;
            budget.wordOperations(6 * bands.size() + 13, 4 * bands.size() + 7);
            move(a, 1);
            move(b, 1);
            for (var r : bands) r.balance += change(r, a) + change(r, b);
            // Only a probe key. Every hit must still survive the original
            // integer balance and physical checks.
            goal -= code(a) + code(b);
            changed = true;
            score = loss;
            if (loss == 0) { cursor = 0; stage = Stage.LIFT; }
        }

        void step() {
            if (product < bands.size()) { index(bands.get(product++)); return; }
            if (head >= eligible) { stage = Stage.DONE; return; }
            // Trade already tests all one- and two-move complements in
            // its first scan (moves[0] = 0). Keep that opportunity before
            // changing the rounded point. Reuse the column weights.
            if (remaining > 0 && head != 0) {
                reroute();
                if (remaining == 0 && stage == Stage.TRADE) rebase();
                return;
            }
            int a = moves[head], first = code(a);
            int start = next, end = next + Math.min(64, eligible - next);
            while (next < end) {
                int b = moves[next++];
                if (a == -b && a != 0) continue;
                int key = first + code(b), want = goal - key;
                long entry = ((long) a << 32) | (b & 0xffffffffL);
                long pair = want == key ? entry : pairs[(want ^ want >>> 16) & (pairs.length - 1)];
                pairs[(key ^ key >>> 16) & (pairs.length - 1)] = entry;
                if (pair == 0 && want != 0) continue;
                int c = (int) (pair >> 32), d = (int) pair;
                if (code(c) + code(d) != want) continue;
                if (valid(a, b, c, d)) {
                    stage = Stage.LIFT;
                    cursor = 0;
                }
                break;
            }
            int visited = next - start;
            budget.wordOperations(10 * visited, 6 * visited);
            if (next >= eligible) next = ++head;
        }

        boolean valid(int a, int b, int c, int d) {
            budget.wordOperations(7 * bands.size() + 40, 4 * bands.size() + 8);
            for (var row : bands) {
                if (row.balance + change(row, a) + change(row, b) + change(row, c) + change(row, d) < 0) return false;
            }
            move(a, 1); move(b, 1); move(c, 1); move(d, 1);
            if (within(a) && within(b) && within(c) && within(d)) return true;
            move(a, -1); move(b, -1); move(c, -1); move(d, -1);
            return false;
        }

        double change(Band r, int i) {
            if (i == 0) return 0;
            return i > 0 ? r.change[i - 1] : -r.change[-i - 1];
        }

        boolean within(int i) {
            if (i == 0) return true;
            var g = groups.get(Math.abs(i) - 1);
            return g.x >= g.low() && g.x <= g.high();
        }

        void move(int i, int direction) {
            if (i != 0) groups.get(Math.abs(i) - 1).x += direction * Integer.signum(i);
        }
    }

    private void lift() {
        var g = groups.get(cursor++);
        long x = (long) g.x;
        count[g.a] = BigInteger.valueOf(x);
        count[g.b] = BigInteger.valueOf(g.total - x);
        if (cursor == groups.size()) {
            solved = true;
            stage = Stage.DONE;
        }
    }

    boolean solved() { return solved; }
    @Override public void close() { budget.release(memory); memory = 0; }
}
