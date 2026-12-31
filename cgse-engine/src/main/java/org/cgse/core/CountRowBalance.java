// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import static java.math.BigInteger.*;

/**
 * Find a sparse price vector using unit row prices, primitive row units or
 * exact capacity ratios. Explicit singleton endpoints lift the answer back
 * into the original matrix. Failure has no semantic meaning. A consumer
 * must check any offer on its exact source.
 */
final class CountRowBalance implements AutoCloseable {
    private final List<ExactLinearProgram.Constraint> rows;
    private final PlanningBudget budget;
    private final PlanningBudget.Meter service = new PlanningBudget.Meter();
    private final int n, m, maxBits;
    private final boolean projectEndpoints;
    private long memory;
    private long lcm = 1;
    private final long[] divisor;
    private boolean content, normalize;
    private final int[] first, next, index, group, size, link, tail, touched, lower, upper;
    private final long[] weight, balance, prefix;
    private final byte[] signs;
    private final boolean[] seen, queued;
    private final ArrayDeque<Integer> pending = new ArrayDeque<>();
    private int cursor, used, count;
    private enum Stage { INDEX, PEEL, TRIM, LCM, LIFT, SCALE, SURVEY, PRIORITY, DROP, OWNERS, CAPACITY, DEMAND, END }
    private Stage stage = Stage.INDEX;
    private final long[] sum;
    private final BigInteger[] price;
    private BigInteger rhs = ZERO;
    private boolean valid;
    private final boolean nonnegative;
    private boolean residual;
    private boolean surveyed, proportionalTried;
    private long gap;
    private int shared, closed;
    private BitSet reflected;
    BitSet reflected() { return valid && reflected != null && !reflected.isEmpty() ? reflected : null; }
    private PriorityQueue<Integer> rank;

    // A positive residual is a valid row for nonnegative physical counts.
    // Signed or projected coordinates still require exact cancellation.
    static CountRowBalance physical(List<ExactLinearProgram.Constraint> rows, int n, PlanningBudget b) {
        return open(rows,n,true,true,b);
    }

    static CountRowBalance open(List<ExactLinearProgram.Constraint> rows, int n, boolean projectEndpoints,
                                PlanningBudget budget) {
        return open(rows,n,projectEndpoints,false,budget);
    }

    private static CountRowBalance open(List<ExactLinearProgram.Constraint> rows, int n, boolean projectEndpoints,
                                        boolean nonnegative, PlanningBudget budget) {
        int m = rows.size();
        if (m < 2 || n < 1) return null;
        long mark = budget.threadTicks(), entries = 0;
        budget.wordOperations(0, m);
        for (var row : rows) entries += row.terms().size();
        if (entries == 0 || entries + m > Integer.MAX_VALUE) return null;
        long bytes = 8192L + 256L*n + 352L*m + 144L*entries;
        if (!budget.tryReserve(bytes)) return null;
        try {
            var trial = new CountRowBalance(rows,n,(int)entries,projectEndpoints,nonnegative,budget,bytes);
            trial.service.includeSearchTicks(budget.threadTicks() - mark);
            return trial;
        } catch (RuntimeException | Error ex) {
            budget.release(bytes);
            throw ex;
        }
    }

    private CountRowBalance(List<ExactLinearProgram.Constraint> rows, int n, int entries, boolean projectEndpoints,
                            boolean nonnegative, PlanningBudget budget, long bytes) {
        this.rows = rows; this.budget = budget; this.n = n; this.m = rows.size();
        this.projectEndpoints = projectEndpoints;
        this.nonnegative = nonnegative;
        memory = bytes;
        maxBits = 62 - (32 - Integer.numberOfLeadingZeros(m - 1));
        first = new int[n]; next = new int[entries]; index = new int[entries]; weight = new long[entries];
        Arrays.fill(first,-1);
        group = new int[m]; size = new int[m]; link = new int[m]; tail = new int[m];
        touched = new int[m]; seen = new boolean[m]; balance = new long[m]; prefix = new long[m];
        lower = new int[n]; upper = new int[n]; signs = new byte[n]; queued = new boolean[n];
        sum = new long[n];
        price = new BigInteger[m]; Arrays.fill(price,ZERO);
        divisor = new long[m]; Arrays.fill(divisor,1L);
    }

    boolean step() {
        if (stage == Stage.END) return true;
        try (var ignored = service.enter(budget)) {
            budget.checkpoint();
            switch (stage) {
                case INDEX -> {
                    if (!add(cursor)) return decline();
                    if (++cursor == m) {
                        cursor = 0;
                        if (balanced() || (residual = affordable())) stage = normalize ? Stage.LCM : Stage.LIFT;
                        else {
                            budget.wordOperations(0,n);
                            for (int j = 0; j < n; j++) enqueue(j);
                            stage = Stage.PEEL;
                        }
                    }
                }
                case PEEL -> {
                    if (!pending.isEmpty()) peel(pending.removeFirst());
                    else if (count == 0) return retry();
                    else if (!balanced()) stage = Stage.TRIM;
                    else stage = normalize ? Stage.LCM : Stage.LIFT;
                }
                case TRIM -> {
                    trim(cursor);
                    if (++cursor == m) {
                        cursor = 0;
                        if (count == 0) return retry();
                        stage = normalize ? Stage.LCM : Stage.LIFT;
                    }
                }
                case LCM -> {
                    budget.wordOperations(0,1);
                    long d = divisor[cursor];
                    if (group[cursor] >= 0 && d != 1) {
                        budget.wordOperations(3,0);
                        long f = d / gcd(lcm, d);
                        if (lcm > Long.MAX_VALUE / f) return decline();
                        lcm *= f;
                    }
                    if (++cursor == m) { cursor = 0; stage = Stage.LIFT; }
                }
                case LIFT -> {
                    if (!lift(cursor)) return retry();
                    if (++cursor == n) {
                        if (count == 0 || rhs.signum() > 0) return retry();
                        if (lcm > 1) {
                            cursor = 0;
                            budget.wordOperations(2,0);
                            rhs = rhs.multiply(BigInteger.valueOf(lcm));
                            stage = Stage.SCALE;
                        } else {
                            valid = true;
                            stage = Stage.END;
                        }
                    }
                }
                case SURVEY, PRIORITY, DROP -> {
                    try {
                        repair();
                    } catch (ArithmeticException unsupported) {
                        // An unavailable endpoint or an overflow declines
                        // this ordering, not a different exact price basis.
                        return proportional();
                    }
                }
                case OWNERS, CAPACITY, DEMAND -> {
                    try {
                        estimate(cursor++);
                    } catch (ArithmeticException wide) {
                        return decline();
                    }
                    if (stage != Stage.END && cursor == m) {
                        cursor = 0;
                        stage = switch (stage) {
                            case OWNERS -> Stage.CAPACITY;
                            case CAPACITY -> Stage.DEMAND;
                            default -> Stage.LIFT;
                        };
                    }
                }
                case SCALE -> {
                    budget.wordOperations(0,1);
                    if (price[cursor].signum() > 0) {
                        budget.wordOperations(3,0);
                        price[cursor] = price[cursor].multiply(BigInteger.valueOf(lcm / divisor[cursor]));
                    }
                    if (++cursor == m) {
                        valid = true;
                        stage = Stage.END;
                    }
                }
            }
            return stage == Stage.END;
        }
    }

    private boolean add(int i) {
        var row = rows.get(i);
        var terms = row.terms();
        if (row.upper().bitLength() > maxBits) return false;
        budget.wordOperations(terms.size()+1, terms.size());
        if (projectEndpoints && terms.size() == 1) {
            group[i] = -1;
            var t = terms.entrySet().iterator().next();
            int j = t.getKey();
            // Unit supports lift without any division. Other singleton
            // rows may be left out, never assumed to constrain the point.
            if (t.getValue().abs().equals(ONE)) {
                int[] best = t.getValue().signum() < 0 ? lower : upper;
                if (best[j] == 0 || row.upper().compareTo(rows.get(best[j]-1).upper()) < 0) best[j] = i+1;
            }
            return true;
        }
        if (terms.isEmpty() && row.upper().signum() >= 0) { group[i] = -1; return true; }
        group[i] = tail[i] = i;
        link[i] = -1;
        size[i] = terms.size()+1;
        long d = content && !normalize ? 1 : Math.abs(row.upper().longValue());
        for (var term : terms.entrySet()) {
            int j = term.getKey();
            var a = term.getValue();
            if (a.bitLength() > maxBits) return false;
            if (a.signum() == 0) continue;
            signs[j] |= (byte)(a.signum() < 0 ? 1 : 2);
            next[used] = first[j]; first[j] = used;
            long v = a.longValue();
            if (d != 1) d = Math.abs(v)==1 ? 1 : gcd(d,Math.abs(v));
            index[used] = i; weight[used++] = v;
            sum[j] += v;
        }
        if (d > 1) {
            content = true;
            if (normalize) {
                budget.wordOperations(terms.size()*3+1,terms.size());
                divisor[i] = d;
                for (int e=used-1; e>=0 && index[e]==i; e--) weight[e] /= d;
                for (var term : terms.entrySet()) {
                    long v = term.getValue().longValue();
                    sum[term.getKey()] -= v - v/d;
                }
            }
        }
        price[i] = ONE;
        count++;
        rhs = rhs.add(BigInteger.valueOf(row.upper().longValue() / divisor[i]));
        return true;
    }

    // The original rows may already balance despite having different
    // common factors. Only a missed discovery can justify a second pass.
    private boolean retry() {
        if (normalize || !content || surveyed) return survey();
        budget.wordOperations(0,n);
        Arrays.fill(first,-1);
        budget.wordOperations(0,n);
        Arrays.fill(sum,0);
        budget.wordOperations(0,m);
        Arrays.fill(price,ZERO);
        rhs = ZERO;
        used = cursor = count = 0;
        normalize = true;
        stage = Stage.INDEX;
        return false;
    }

    private boolean liftable(int j) {
        return signs[j] == 2 && lower[j] > 0 || signs[j] == 1 && upper[j] > 0;
    }

    private void enqueue(int j) {
        if (queued[j] || signs[j] == 0) return;
        if (liftable(j)) return;
        pending.addLast(j);
        queued[j] = true;
    }

    private void peel(int j) {
        queued[j] = false;
        int k = 0;
        for (int x = first[j]; x != -1; x = next[x]) {
            budget.wordOperations(1,1);
            int owner = group[index[x]];
            if (owner < 0) continue;
            if (!seen[owner]) {
                seen[owner] = true;
                touched[k++] = owner;
                balance[owner] = 0;
            }
            balance[owner] += weight[x];
        }
        // Every active group has a common 0/1 multiplier. A column with
        // exactly two opposite contributions forces their multipliers equal.
        long plus = 0, minus = 0;
        int active = 0;
        budget.wordOperations(k,k);
        for (int t=0; t<k; t++) {
            int a = touched[t]; seen[a] = false;
            long v = balance[a];
            if (v == 0) continue;
            touched[active++] = a;
            if (v>0) plus += v;
            else minus -= v;
        }
        if (plus == minus) {
            if (active == 2) {
                int a = touched[0], b = touched[1];
                if (size[a] > size[b]) move(b,a);
                else move(a,b);
            }
            return;
        }
        // A selected group needs the opposite magnitude in the interval
        // spanned by all other groups and divisible by their common divisor.
        long gcd = 0;
        for (int t=0; t<active; t++) {
            prefix[t] = gcd;
            gcd = gcd(gcd, Math.abs(balance[touched[t]]));
        }
        gcd = 0;
        for (int t=active-1; t>=0; t--) {
            int a = touched[t];
            long v = balance[a], other = gcd(prefix[t],gcd);
            if (v>minus || -v>plus || other!=0 && v%other!=0) move(a,-1);
            gcd = gcd(gcd,Math.abs(v));
        }
    }

    // For selected rows S, score G(S) = sum(b_i) - sum_j min(c_j*x_j),
    // c_j = sum_i a_ij. Use only explicit singleton bounds and physical
    // nonnegativity. A smaller G gets closer to a tight row combination.
    // Scores never certify anything. LIFT reconstructs original prices and
    // the caller independently checks any proposed negative certificate.
    private boolean survey() {
        if (!nonnegative || used == 0) return decline();
        // Deletion requires a shared column whose residual is closed.
        // Otherwise move directly to proportional capacity pricing.
        if (surveyed || closed == 0) return proportional();
        long extra = 256L + 96L*m;
        if (!budget.tryReserveSpare(extra)) return proportional();
        memory += extra;
        surveyed = residual = true;
        normalize = false;
        lcm = 1;
        stage = Stage.SURVEY;
        cursor = count = 0;
        rhs = ZERO;
        budget.wordOperations(0,n+m);
        Arrays.fill(sum,0);
        Arrays.fill(price,ZERO);
        rank = new PriorityQueue<>((a,c) -> {
            budget.wordOperations(1,2);
            int v = Long.compare(balance[c], balance[a]);
            return v!=0?v:Integer.compare(a,c);
        });
        return false;
    }

    // Reuse original incidence and the group arrays. Every inferred
    // multiplier must still lift against the original, unscaled rows.
    private boolean proportional() {
        if (shared == 0 || proportionalTried) return decline();
        proportionalTried = true;
        rank = null;
        budget.wordOperations(0,2*n + m);
        Arrays.fill(first,-1);
        Arrays.fill(sum,0);
        Arrays.fill(price,ZERO);
        cursor = count = 0;
        surveyed = residual = true;
        normalize = false;
        lcm = 1;
        rhs = ZERO;
        stage = Stage.OWNERS;
        return false;
    }

    // Give each capacity row unit price and try to pay the opposing
    // requirement rows at exact per-unit exchange rates. The row with
    // greatest total incident load proposes a capacity for each mixed
    // column. Ranking ignores unary-backed anchors and is not a proof.
    private void estimate(int i) {
        var row = rows.get(i);
        var terms = row.terms();
        budget.wordOperations(0,1);
        if (terms.size() <= 1) return;
        if (stage == Stage.OWNERS) {
            group[i] = 0;
            long load = 0;
            budget.wordOperations(3*terms.size(),2*terms.size());
            for (var e : terms.entrySet())
                if (signs[e.getKey()] == 3) load = Math.addExact(load,Math.abs(e.getValue().longValueExact()));
            balance[i] = load;
            for (var t : terms.entrySet()) {
                int j = t.getKey();
                if (signs[j] != 3) continue;
                int prior = first[j];
                if (prior >= 0) {
                    if (balance[prior] > load) continue;
                    if (balance[prior] == load) {
                        budget.wordOperations(3,1);
                        long a = t.getValue().longValueExact();
                        long b = rows.get(prior).terms().get(j).longValueExact();
                        if (Math.abs(a) < Math.abs(b) || Math.abs(a) == Math.abs(b) && a <= b) continue;
                    }
                    group[prior]--;
                }
                group[i]++;
                first[j] = i;
            }
            return;
        }

        long rate = 1;
        if (stage == Stage.CAPACITY) {
            if (group[i] == 0) return;
            budget.wordOperations(terms.size(),terms.size());
            for (var t : terms.entrySet()) {
                int j = t.getKey();
                if (signs[j] == 3 && first[j] != i) {
                    decline();
                    return;
                }
                if (t.getValue().signum() < 0) {
                    if (reflected == null) {
                        long extra = 64L + (n+7L)/8;
                        if (!budget.tryReserveSpare(extra)) {
                            decline();
                            return;
                        }
                        memory += extra;
                        reflected = new BitSet(n);
                    }
                    reflected.set(j);
                }
            }
        } else {
            if (group[i] != 0) return;
            // A column with a physical lower premise and no negative
            // non-unit term is payable entirely by that premise. For
            // every other term require an exact, common conversion rate.
            rate = 0;
            for (var term : terms.entrySet()) {
                int j = term.getKey();
                budget.wordOperations(0,1);
                if (signs[j] == 2 && lower[j] > 0) continue;
                long amount = -term.getValue().longValueExact();
                if (amount == 0 || sum[j] == 0 || (amount < 0) != (sum[j] < 0)) return;
                budget.wordOperations(2,0);
                long q = sum[j]/amount;
                if (sum[j]%amount != 0 || rate != 0 && rate != q) return;
                rate = q;
            }
            if (rate == 0) return;
        }

        budget.wordOperations(2*terms.size()+2,terms.size());
        price[i] = BigInteger.valueOf(rate);
        count++;
        rhs = rhs.add(row.upper().multiply(price[i]));
        for (var term : terms.entrySet()) {
            int j = term.getKey();
            sum[j] = Math.addExact(sum[j],Math.multiplyExact(rate,term.getValue().longValueExact()));
        }
    }

    private long min(int j,long a) {
        if (a==0) return 0;
        if (a>0) return lower[j]==0?0:Math.multiplyExact(a,Math.negateExact(rows.get(lower[j]-1).upper().longValueExact()));
        if (upper[j]==0) throw new ArithmeticException();
        return Math.multiplyExact(a,rows.get(upper[j]-1).upper().longValueExact());
    }

    // Exact score reduction G(S) - G(S without row i).
    private long gain(int i) {
        var r = rows.get(i);
        long d = r.upper().longValueExact();
        budget.wordOperations(6*r.terms().size(),4*r.terms().size());
        for (var e : r.terms().entrySet()) {
            int j=e.getKey();
            long c=sum[j];
            d = Math.addExact(d,Math.subtractExact(min(j,Math.subtractExact(c,e.getValue().longValueExact())),min(j,c)));
        }
        return d;
    }

    private void repair() {
        if (stage == Stage.SURVEY) {
            var r = rows.get(cursor);
            budget.wordOperations(1,1);
            if (r.terms().size() > 1) {
                price[cursor] = ONE;
                count++;
                rhs = rhs.add(r.upper());
                budget.wordOperations(r.terms().size(),r.terms().size());
                for (var e : r.terms().entrySet())
                    sum[e.getKey()] = Math.addExact(sum[e.getKey()],e.getValue().longValueExact());
            }
            if (++cursor == m) {
                gap = rhs.longValueExact();
                budget.wordOperations(3*n,n);
                for (int j=0; j<n; j++) gap = Math.subtractExact(gap,min(j,sum[j]));
                cursor = 0;
                stage = Stage.PRIORITY;
            }
        } else if (stage == Stage.PRIORITY) {
            int i = cursor++;
            budget.wordOperations(0,1);
            if (price[i].signum() > 0 && (balance[i] = gain(i)) > 0) rank.add(i);
            if (cursor == m) {
                cursor = 0;
                stage = Stage.DROP;
            }
        } else if (rank.isEmpty()) {
            proportional();
        } else {
            // Queue priorities may be stale after a deletion. Reprice on
            // the live sum before modifying the selected row set.
            int i = rank.remove();
            long improvement = gain(i);
            if (improvement <= 0) return;
            var r = rows.get(i);
            price[i] = ZERO;
            count--;
            rhs = rhs.subtract(r.upper());
            gap = Math.subtractExact(gap,improvement);
            budget.wordOperations(r.terms().size()+2,r.terms().size());
            for (var e : r.terms().entrySet())
                sum[e.getKey()] = Math.subtractExact(sum[e.getKey()],e.getValue().longValueExact());
            if (gap <= 0 && count > 0) stage = Stage.LIFT;
        }
    }

    private boolean affordable() {
        if (!nonnegative || count == 0) return false;
        BigInteger d = rhs;
        boolean supported = true;
        budget.wordOperations(0,n);
        for (int j = 0; j < n; j++) {
            long v = sum[j];
            if (!normalize && signs[j] == 3) {
                shared++;
                if (v == 0) closed++;
            }
            if (v == 0 || !supported) continue;
            int id = (v > 0 ? lower[j] : upper[j])-1;
            if (id < 0) {
                if (v < 0) supported = false;
            } else {
                budget.wordOperations(3,1);
                d = d.add(BigInteger.valueOf(Math.abs(v)).multiply(rows.get(id).upper()));
            }
        }
        return supported && d.signum() <= 0;
    }

    private boolean balanced() {
        budget.wordOperations(0,n);
        for (int j = 0; j < n; j++)
            if (sum[j] != 0 && !liftable(j)) return false;
        return true;
    }

    // No more forced equalities. Try a zero price for one unlinked
    // row at a time if this decreases the residual without changing
    // its sign in any required column. Only the trial prices change.
    // Lifting and verification still use all the original rows.
    private void trim(int i) {
        budget.wordOperations(0,1);
        if (group[i] != i || link[i] >= 0) return;
        long d = divisor[i];
        boolean useful = false;
        for (var e : rows.get(i).terms().entrySet()) {
            budget.wordOperations(d == 1 ? 1 : 2,1);
            int j = e.getKey();
            if (liftable(j)) continue;
            long x = e.getValue().longValue() / d;
            if (x > 0 ? x > sum[j] : x < 0 && x < sum[j]) return;
            if (x != 0) useful = true;
        }
        if (useful) move(i,-1);
    }

    private long gcd(long a,long b) {
        int cost=1;
        while (b != 0) {
            long r = a%b; a=b; b=r;
            cost++;
        }
        budget.wordOperations(cost,0);
        return a;
    }

    private void move(int a,int b) {
        for (int i=a; i!=-1; i=link[i]) {
            group[i] = b;
            var terms = rows.get(i).terms();
            budget.wordOperations(1,terms.size());
            if (b >= 0) {
                for (int j : terms.keySet()) enqueue(j);
            } else {
                price[i] = ZERO;
                count--;
                long d = divisor[i];
                budget.wordOperations((d==1 ? 1 : 2)*terms.size()+1,0);
                rhs = rhs.subtract(BigInteger.valueOf(rows.get(i).upper().longValue()/d));
                for (var e : terms.entrySet()) {
                    sum[e.getKey()] -= e.getValue().longValue()/d;
                    if (stage == Stage.PEEL) enqueue(e.getKey());
                }
            }
        }
        if (b>=0) {
            link[tail[b]] = a;
            tail[b] = tail[a];
            size[b] += size[a];
        }
    }

    private boolean lift(int j) {
        budget.wordOperations(0,1);
        long value = sum[j];
        if (value == 0) return true;
        if (value == Long.MIN_VALUE) return false;
        int id = (value>0 ? lower[j] : upper[j])-1;
        if (id < 0) return residual && value > 0;
        budget.wordOperations(3,1);
        price[id] = BigInteger.valueOf(Math.abs(value));
        rhs = rhs.add(price[id].multiply(rows.get(id).upper()));
        return true;
    }

    // Try to expose capacities outside the sparse price support, too.
    // Let P and D sum the positive and the negated negative right sides.
    // Pricing capacities by D and demands by P cancels the entire RHS.
    // Recheck every *original* column: if the combination is nonnegative
    // on physical counts, every row has zero slack. The modular verifier
    // then needs only the capacities, without any projected assumptions.
    CountCongruence tightCapacities() {
        if (!nonnegative || !valid || rhs.signum() != 0) return null;
        BigInteger capacity = ZERO, demand = ZERO;
        long terms = 0;
        for (var row : rows) {
            budget.check();
            if (row.upper().signum() < 0) demand = demand.subtract(row.upper());
            else {
                capacity = capacity.add(row.upper());
                terms += row.terms().size();
            }
        }
        if (capacity.signum() == 0 || demand.signum() == 0) return null;
        long bytes = 4096L + 128L * n + 256L * m + 160L * terms;
        if (!budget.tryReserveSpare(bytes)) return null;
        try {
            var residual = new BigInteger[n];
            Arrays.fill(residual, ZERO);
            for (var row : rows) {
                var multiplier = row.upper().signum() < 0 ? capacity : demand;
                for (var term : row.terms().entrySet()) {
                    budget.check();
                    int id = term.getKey();
                    residual[id] = residual[id].add(multiplier.multiply(term.getValue()));
                }
            }
            budget.wordOperations(0, n);
            for (var value : residual) if (value.signum() < 0) return null;
            var pairs = new ArrayList<ExactLinearProgram.Constraint>();
            for (var row : rows) {
                if (row.upper().signum() < 0 || row.terms().size() < 2) continue;
                budget.wordOperations(0, row.terms().size());
                var reverse = new ExactLinearProgram.RowBuilder();
                row.terms().forEach((id, value) -> reverse.add(id, value.negate()));
                pairs.add(row);
                pairs.add(reverse.build(row.upper().negate()));
            }
            return pairs.isEmpty() ? null : new CountCongruence(pairs, n, budget);
        } finally { budget.release(bytes); }
    }

    private boolean decline() { stage=Stage.END; return true; }
    long work() { return service.work(); }
    BigInteger[] prices() { return valid ? price : null; }
    BigInteger right() { return valid ? rhs : null; }

    @Override public void close() {
        rank = null;
        budget.release(memory);
        memory = 0;
    }
}
