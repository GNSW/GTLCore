// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.lang.Math.*;
import org.cgse.core.ExactLinearProgram.Constraint;

/**
 * A resumable candidate generator. A table represents all legal states of a
 * disjoint tight row, not combinations of states of different rows. Each
 * incident row sees the total contribution of that table. No negative result
 * or proof may escape a domain refusal or an exhausted search.
 */
final class CountCarrierTable implements CountContinuation {
    private enum Stage { INPUT, PRICES, COVER, TABLE, PAIR, LINK, FILTER, CHOOSE, TRY, VERIFY, DONE }

    private final PlanningBudget b;
    private final int n, m;
    private List<Constraint> rows;
    private BigInteger[] lo, hi, prices, result, pendingPoint;
    private CountCarrierPrices.Verified certified;
    private BitSet grouping;
    private int[] groupingRows;
    private CountCarrierPrices.Estimate estimator;
    private CountCarrierPrices.Check verifier;
    private CountCarrierPrices.Cover cover;
    private boolean flipped;
    private boolean paused, closed;
    private final PlanningBudget.Meter service = new PlanningBudget.Meter();
    private long until, held;
    private Stage stage = Stage.INPUT;
    private int position, groupCount, groupIndex;
    private long failures;
    private int depthMark;
    private long completed;
    private int[] lower, upper, owner, index, assignment;
    private Cell[] cells;
    private HashMap<Integer, Integer> unmatched;
    private long indexBytes;
    private Group[] blocks;
    private Row[] constraints;
    private ArrayDeque<Row> queue = new ArrayDeque<>();
    private ArrayDeque<Undo> trail = new ArrayDeque<>();
    private ArrayDeque<Choice> stack = new ArrayDeque<>();
    private long[][] prefix;
    private long[] suffix, scratch;
    private int wordCap, rowCap;
    private long allocatedScratch;

    static CountCarrierTable create(List<Constraint> rows, BigInteger[] lower, BigInteger[] upper,
            PlanningBudget budget, long quantum, BigInteger[] prices) {
        if (lower.length == 0 || rows.isEmpty() || lower.length != upper.length || quantum <= 0
                || prices != null && prices.length != rows.size())
            return null;
        long bytes = 2048L + 512L * lower.length + 512L * rows.size();
        if (!budget.tryReserve(bytes)) return null;
        try {
            return new CountCarrierTable(rows, lower, upper, budget, quantum, prices, bytes);
        } catch (RuntimeException | Error failure) {
            budget.release(bytes);
            throw failure;
        }
    }

    private CountCarrierTable(List<Constraint> rows, BigInteger[] lo, BigInteger[] hi, PlanningBudget budget,
            long quantum, BigInteger[] prices, long bytes) {
        b = budget;
        held = bytes;
        n = lo.length;
        m = rows.size();
        long setup = b.threadSearchTicks();
        b.wordOperations(0, addExact(m, multiplyExact(2, n)));
        this.rows = List.copyOf(rows);
        this.lo = lo.clone();
        this.hi = hi.clone();
        this.prices = prices == null ? null : prices.clone();
        lower = new int[n];
        upper = new int[n];
        owner = new int[n];
        index = new int[n];
        assignment = new int[n];
        cells = new Cell[m];
        until = CountContinuation.deadline(0, quantum, b);
        service.includeSearchTicks(b.threadSearchTicks() - setup);
    }

    public boolean matches(List<Constraint> source, BigInteger[] lower, BigInteger[] upper) {
        return !closed && rows.equals(source) && Arrays.equals(lo, lower) && Arrays.equals(hi, upper);
    }

    public long work() { return service.search(); }

    boolean buildingBlocks() { return stage == Stage.TABLE && position >= 0; }

    // A failed branch removes a disjoint part of this finite search.
    // Marginal credit falls as the same depth is revisited.
    public long progress() { return completed + depthMark + (long) StrictMath.sqrt(failures); }

    public boolean paused() { return paused; }

    public BigInteger[] counts() { return result == null ? null : result.clone(); }

    public void resume(long quantum) {
        if (closed || !paused || stage == Stage.DONE) throw new IllegalStateException("Not suspended");
        try {
            until = CountContinuation.deadline(work(), quantum, b);
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
        paused = false;
    }

    public void close() {
        if (closed) return;
        closed = true;
        paused = false;
        rows = null;
        lo = hi = prices = pendingPoint = null;
        certified = null;
        grouping = null;
        groupingRows = null;
        estimator = null;
        verifier = null;
        cover = null;
        lower = upper = owner = index = assignment = null;
        cells = null;
        unmatched = null;
        blocks = null;
        constraints = null;
        queue = null;
        trail = null;
        stack = null;
        prefix = null;
        suffix = scratch = null;
        b.release(held);
        held = 0;
    }

    public boolean step() {
        if (closed || paused || stage == Stage.DONE) return true;
        try (var ignored = service.enter(b)) {
            b.checkpoint();
            advance();
        } catch (Stop | ArithmeticException refusal) {
            stage = Stage.DONE;
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
        if (stage == Stage.DONE) return true;
        paused = work() >= until;
        return paused;
    }

    private void advance() {
        switch (stage) {
            case INPUT -> {
                if (position < n) {
                    b.check();
                    if (lo[position] == null || hi[position] == null) throw new Stop();
                    lower[position] = lo[position].intValueExact();
                    upper[position] = hi[position].intValueExact();
                    if (lower[position] > upper[position]) throw new Stop();
                    position++;
                } else if (position - n < m) {
                    cells[position - n] = new Cell(rows.get(position - n));
                    position++;
                } else {
                    stage = Stage.PRICES;
                    position = 0;
                }
            }
            case PRICES -> {
                if (prices == null) {
                    if (estimator == null) estimator = new CountCarrierPrices.Estimate(rows, n, this::claim);
                    if (!estimator.step(b)) break;
                    prices = estimator.result();
                    groupingRows = estimator.groups();
                    estimator = null;
                    if (prices == null) throw new Stop();
                }
                if (verifier == null) verifier = new CountCarrierPrices.Check(rows, lo, hi, prices, this::claim);
                if (!verifier.step(b)) break;
                certified = verifier.result();
                verifier = null;
                if (certified == null || certified.contradiction()) {
                    stage = Stage.DONE;
                } else
                    stage = Stage.COVER;
            }
            case COVER -> {
                if (groupingRows == null) {
                    if (cover == null) cover = new CountCarrierPrices.Cover(rows, n, flipped ? 1 : -1, certified);
                if (!cover.step(b)) break;
                groupingRows = cover.result();
                cover = null;
                if (groupingRows == null) {
                    if (flipped) throw new Stop();
                    flipped = true;
                    break;
                }
        }
        grouping = new BitSet(m);
        pay(0, n);
        for (int r : groupingRows) {
            if (!certified.tight(r)) throw new Stop();
            grouping.set(r);
        }
        groupingRows = null;
        groupCount = grouping.cardinality();
        blocks = new Group[groupCount];
        position = grouping.nextSetBit(0);
        stage = Stage.TABLE;
        completed++;
    }
            case TABLE -> {
                if (position < 0) {
                    position = 0;
                    groupIndex = 0;
                    indexBytes = 256L + 160L * m;
                    if (m != groupCount && b.tryReserveSpare(indexBytes)) {
                        held += indexBytes;
                        unmatched = new HashMap<>();
                        stage = Stage.PAIR;
                    } else {
                        constraints = new Row[m - groupCount];
                        stage = Stage.LINK;
                    }
                    break;
                }
                if (blocks[groupIndex] == null) blocks[groupIndex] = new Group(cells[position], groupIndex);
                if (blocks[groupIndex].advance()) {
                    groupIndex++;
                    completed++;
                    position = grouping.nextSetBit(position + 1);
                }
            }
            case PAIR -> {
                if (position < m) {
                    pair(position++);
                } else {
                    unmatched = null;
                    free(indexBytes);
                    pay(0, 1 + (m >>> 6));
                    constraints = new Row[m - grouping.cardinality()];
                    position = 0;
                    stage = Stage.LINK;
                }
            }
            case LINK -> {
                position = grouping.nextClearBit(position);
                if (position >= m) {
                    stage = Stage.FILTER;
                    completed++;
                    break;
                }
                Row row = constraints[groupIndex];
                if (row == null) {
                    constraints[groupIndex] = new Row(cells[position], cells[position].paired || certified.tight(position));
                } else if (row.nextEdge()) {
                    row.schedule();
                    position++;
                    groupIndex++;
                    completed++;
                }
            }
            case FILTER -> {
                if (queue.isEmpty()) {
                    stage = Stage.CHOOSE;
                } else {
                    Row row = queue.removeFirst();
                    row.scheduled = false;
                    if (!row.filter()) stage = Stage.TRY;
                }
            }
            case CHOOSE ->
                choose();
            case TRY -> {
                if (stack.isEmpty()) {
                    stage = Stage.DONE;
                    break;
                }
                Choice f = stack.peek();
                if (f.next != 0) {
                    if (!restore(f.mark)) break;
                    failures++;
                }
                if (f.next == f.values.length) {
                    stack.pop();
                    free(f.bytes);
                    break;
                }
                int at = f.values[f.next++];
                f.edge.group.mark(f.edge.support[at]);
                if (f.edge.group.trim()) stage = Stage.FILTER;
            }
            case VERIFY -> {
                if (position < m) {
                    Cell row = cells[position++];
                    long sum = 0;
                    pay(row.coeff.length, row.coeff.length);
                    for (int j = 0; j < row.vars.length; j++)
                        sum = addExact(sum, (long) row.coeff[j] * assignment[row.vars[j]]);
                    if (sum > row.right) throw new AssertionError("Invalid original row");
                } else {
                    if (pendingPoint == null) pendingPoint = new BigInteger[n];
                    int j = position++ - m;
                    pay(1, 1);
                    if (assignment[j] < lower[j] || assignment[j] > upper[j])
                        throw new AssertionError("Invalid box");
                    pendingPoint[j] = BigInteger.valueOf(assignment[j]);
                    if (j + 1 == n) {
                        result = pendingPoint;
                        pendingPoint = null;
                        stage = Stage.DONE;
                    }
                }
            }
            default ->
                throw new IllegalStateException();
        }
    }

    private final class Choice {
        final Edge edge;
        final int[] values;
        final long bytes;
        final int mark;
        int next;
        Choice(Edge edge,int[] values,long bytes){
            this.edge=edge;this.values=values;this.bytes=bytes;
            mark=trail.size();
        }
    }

    static final class Stop extends RuntimeException {
        Stop(){super(null,null,false,false);}
    }
    void claim(long bytes){
        if(bytes<0 || !b.tryReserve(bytes))throw new Stop();
        held+=bytes;
    }
    void free(long bytes){held-=bytes;b.release(bytes);}
    void pay(int ints,int scans){b.wordOperations(ints,scans);}
    static int absInt(int x){if(x==Integer.MIN_VALUE)throw new Stop();return abs(x);}
    int gcd(int a,int c){
        int steps=0;
        while(c!=0){int t=a%c;a=c;c=t;steps++;}
        pay(steps,0);
        return a;
    }
    // Pricing need not give positive weight to both sides of an explicit equality.
    // The constraint constructor orders columns. Use a signature only to locate
    // a possible mate and check every signed term and RHS before folding it.
    // An unrelated collision leaves more rows for the ordinary filter.
    private void pair(int p) {
        Cell a = cells[p];
        int k = a.vars.length;
        if (k == 0) return;
        pay(7, 4);
        int key = 31 * (31 * a.vars[0] + a.vars[k - 1]) + k;
        key = 31 * key + (a.coeff[0] < 0 ? -a.right : a.right);
        Integer q = unmatched.put(key, p);
        if (q == null) return;
        Cell c = cells[q];
        if (a.right != -(long) c.right || k != c.vars.length) return;
        pay(multiplyExact(2, k), multiplyExact(4, k));
        for (int i = 0; i < k; i++)
            if (a.vars[i] != c.vars[i] || a.coeff[i] != -(long) c.coeff[i]) return;
        unmatched.remove(key);
        // The blocks are complete. Their defining rows are already exact.
        // Keep one exact linked row only when neither face defines a block.
        if (grouping.get(p)) grouping.set(q);
        else {
            grouping.set(p);
            c.paired = true;
        }
    }

    final class Cell {
        final int[] vars,coeff;
        final int right,sign;
        boolean paired;
        Cell(Constraint r){
            right=r.upper().intValueExact();int k=r.terms().size();
            claim(96L+64L*k);
            vars=new int[k];coeff=new int[k];
            int i=0;boolean pos=false,neg=false;
            for(var t:

                      r.terms().entrySet()){
                          b.check();
                          int v = t.getValue().intValueExact();
                          if (v == 0 || t.getKey() < 0 || t.getKey() >= n) throw new Stop();
                          vars[i] = t.getKey();
                          coeff[i++] = v;
                          pos |= v > 0;
                          neg |= v < 0;
                      }

                      sign = pos == neg ? 0 : pos ? 1 : -1;
}
}

final class Group {
    final int[] vars, coef;
    final long[] leftMin, leftMax;
    final ArrayList<int[]> states = new ArrayList<>();
    final ArrayList<Edge> edges = new ArrayList<>();
    long[] marks;
    long[] live;
    int depth;
    final long[] from, to, residual;
    final int[] point;

    Group(Cell source, int id) {
        vars = source.vars;
        int k = vars.length;
        coef = new int[k];
        leftMin = new long[k + 1];
        leftMax = new long[k + 1];
        from = new long[k];
        to = new long[k];
        residual = new long[k];
        point = new int[k];
        pay(2 * k, k);
        for (int i = k - 1; i >= 0; i--) {
            int j = vars[i];
            owner[j] = id;
            index[j] = i;
            coef[i] = absInt(source.coeff[i]);
            leftMin[i] = addExact(leftMin[i + 1], (long) lower[j] * coef[i]);
            leftMax[i] = addExact(leftMax[i + 1], (long) upper[j] * coef[i]);
        }
        enter(0, (long) source.sign * source.right);
    }

    void enter(int i, long rest) {
        pay(3, 1);
        int c = coef[i];
        residual[i] = rest;
        from[i] = max(lower[vars[i]], Math.floorDiv(addExact(subtractExact(rest, leftMax[i + 1]), c - 1L), c));
        to[i] = min(upper[vars[i]], Math.floorDiv(subtractExact(rest, leftMin[i + 1]), c));
    }

    boolean advance() {
        while (depth >= 0 && from[depth] > to[depth]) depth--;
        if (depth >= 0) {
            int old = depth;
            int x = toIntExact(from[depth]++);
            point[depth] = x;
            if (depth + 1 < vars.length) {
                enter(++depth, subtractExact(residual[old], (long) x * coef[old]));
            } else {
                claim(48L + 4L * point.length);
                pay(1, point.length);
                states.add(point.clone());
            }
            return false;
        }
        int size = states.size();
        if (size == 0) throw new Stop();
        int words = (size + 63) >>> 6;
        claim(128L + 16L * words);
        live = new long[words];
        marks = new long[words];
        Arrays.fill(live, -1L);
        live[words - 1] >>>= (-size) & 63;
        return true;
    }

    void mark(long[] bits) {
        pay(0, bits.length);
        for (int j = 0; j < bits.length; j++) marks[j] |= bits[j];
    }

    boolean trim() {
        boolean changed = false, alive = false;
        for (int j = 0; j < live.length; j++) {
            long v = marks[j] & live[j];
            marks[j] = 0;
            changed |= v != live[j];
            alive |= v != 0;
            marks[j] = v;
        }
        pay(0, live.length);
        if (!alive) {
            Arrays.fill(marks, 0L);
            return false;
        }
        if (changed) {
            long bytes = 80L + 8L * live.length;
            claim(bytes);
            trail.push(new Undo(this, live, bytes));
            live = marks.clone();
            pay(0, live.length);

            for (Edge e : edges) e.refresh(true);
        }
        pay(0, marks.length);
        Arrays.fill(marks, 0L);
        return true;
    }

    int[] any() {
        for (int i = 0; i < live.length; i++)
            if (live[i] != 0) return states.get(i * 64 + Long.numberOfTrailingZeros(live[i]));
        throw new AssertionError("empty table");
    }
}

record Undo(Group group, long[] old, long bytes) {
}

boolean restore(int mark) {
    pay(0, queue.size());
    for (Row r : queue) r.scheduled = false;
    queue.clear();
    if (trail.size() == mark) return true;
    var u = trail.pop();
    u.group.live = u.old;
    for (Edge e : u.group.edges) e.refresh(false);
    free(u.bytes);
    return false;
}

final class Edge {
    final Row row;
    final Group group;
    int[] values, possible;
    int stride;
    long[][] support;
    int size;
    int[] multipliers;
    TreeMap<Integer, long[]> bins;
    int statesSeen, nonzero;

    Edge(Row row, Group group, int[] weights) {
        this.row = row;
        this.group = group;
        multipliers = weights;
        bins = new TreeMap<>();
        for (int a : weights)
            if (a != 0) nonzero++;
    }

    // Project a native support word at a time. A table may contain
    // thousands of states even if the row itself has only a few terms.
    boolean build() {
        if (statesSeen < group.states.size()) {
            int batch = min(Long.SIZE, group.states.size() - statesSeen);
            int comparisons = Integer.SIZE - Integer.numberOfLeadingZeros(bins.size() + batch);
            pay(multiplyExact(batch, nonzero + 2), multiplyExact(batch, multipliers.length + comparisons + 1));
            for (int i = 0; i < batch; i++) {
                int id = statesSeen++;
                int[] tuple = group.states.get(id);
                long v = 0;
                for (int j = 0; j < tuple.length; j++)
                    if (multipliers[j] != 0) v = addExact(v, (long) multipliers[j] * tuple[j]);
                int val = toIntExact(v);
                long[] bits = bins.get(val);
                if (bits == null) {
                    claim(128L + 8L * group.live.length);
                    bits = new long[group.live.length];
                    bins.put(val, bits);
                }
                bits[id >>> 6] |= 1L << id;
            }
            return false;
        }
        claim(160L + 24L * bins.size());
        values = new int[bins.size()];
        possible = new int[values.length];
        support = new long[values.length][];
        pay(0, bins.size());
        for (var ent : bins.entrySet()) {
            values[size] = ent.getKey();
            possible[size] = size;
            support[size] = ent.getValue();
            size++;
        }
        group.edges.add(this);
        stride = modulus();
        bins = null;
        multipliers = null;
        return true;
    }

    void refresh(boolean notify) {
        // Reductions only remove states. Expanding a full edge and
        // shrinking a singleton cannot change their projections.
        if (notify ? size == 1 : size == values.length) {
            pay(0,1);
            return;
        }
        int old = size, steps = 0;
        int end = notify ? old : values.length;
        size = 0;
        for (int at = 0; at < end; at++) {
            int i = notify ? possible[at] : at;
            long[] mask = support[i];
            for (int k = 0; k < mask.length; k++) {
                steps++;
                if ((group.live[k] & mask[k]) != 0) {
                    possible[size++] = i;
                    break;
                }
            }
        }
        pay(0, steps + end);
        if (size == 0) throw new AssertionError("Inconsistent supports");
        if (old != size) stride = modulus();
        if (notify && size < old) row.schedule();
        if (!notify && size > old) row.dirty = true;
    }

    int modulus() {
        int v = 0;
        for (int j = 1; j < size && v != 1; j++) {
            pay(1, 0);
            v = gcd(v, subtractExact(value(j), minValue()));
        }
        return v;
    }

    int value(int k) { return values[possible[k]]; }

    int minValue() { return value(0); }

    int maxValue() { return value(size - 1); }

    int span() { return subtractExact(maxValue(), minValue()); }
}

void ensure(int rows, int words) {
    if (rows <= rowCap && words <= wordCap) return;
    rows = max(rows, rowCap);
    words = max(words, wordCap);
    long bytes = multiplyExact(rows + 3L, 40L + 8L * words);
    claim(bytes);
    prefix = new long[rows + 1][words];
    suffix = new long[words];
    scratch = new long[words];
    rowCap = rows;
    wordCap = words;
    free(allocatedScratch);
    allocatedScratch = bytes;
}

void forward(long[] from, long[] to, int delta, int words) {
    int offset = delta >>> 6, shift = delta & 63;
    if (offset >= words) return;
    pay(0, (words - offset) * (shift == 0 ? 1 : 2));
    for (int i = offset; i < words; i++) {
        long v = from[i - offset] << shift;
        if (shift != 0 && i != offset) v |= from[i - offset - 1] >>> (64 - shift);
        to[i] |= v;
    }
}

boolean backward(long[] from, long[] to, long[] before, int delta, int words) {
    int offset = delta >>> 6, shift = delta & 63;
    if (offset >= words) return false;
    pay(0, (words - offset) * (shift == 0 ? 2 : 3));
    boolean support = false;
    for (int i = 0; i < words - offset; i++) {
        long v = from[i + offset] >>> shift;
        if (shift != 0 && i + offset + 1 < words) v |= from[i + offset + 1] << (64 - shift);
        to[i] |= v;
        support |= (v & before[i]) != 0;
    }
    return support;
}

final class Row {
    final boolean exact;
    final int target;
    final Edge[] edges, free;
    final int[] pre;
    int count;
    boolean scheduled;
    long lo, hi;
    int choices, widest;
    double variance;
    double score;
    boolean dirty;
    Iterator<Map.Entry<Integer, int[]>> pending;
    int next;
    long staged;

    Row(Cell cell, boolean exact) {
        this.exact = exact;
        this.target = cell.right;
        pay(cell.vars.length, cell.vars.length);
        var terms = new TreeMap<Integer, int[]>();
        for (int j = 0; j < cell.vars.length; j++) {
            int x = cell.vars[j], id = owner[x];
            int[] c = terms.computeIfAbsent(id, k -> {
                // A sparse row can touch one variable of many wide blocks.
                // Account for projection buffers before allocating them.
                int width = blocks[k].vars.length;
                long bytes = 96L + 4L * width;
                claim(bytes);
                staged += bytes;
                return new int[width];
            });
            c[index[x]] = cell.coeff[j];
        }
        edges = new Edge[terms.size()];
        free = new Edge[terms.size()];
        pre = new int[terms.size() + 1];
        pending = terms.entrySet().iterator();
    }

    boolean nextEdge() {
        if (next == edges.length) {
            pending = null;
            free(staged);
            staged = 0;
            return true;
        }
        if (edges[next] == null) {
            var e = pending.next();
            edges[next] = new Edge(this, blocks[e.getKey()], e.getValue());
        }
        if (edges[next].build()) next++;
        return false;
    }

    void schedule() {
        if (!scheduled) {
            scheduled = true;
            queue.add(this);
        }
    }

    void gather() {
        lo = hi = 0;
        count = choices = widest = 0;
        score = variance = 0;
        dirty = false;
        pay(2 * edges.length, edges.length);
        for (Edge e : edges) {
            lo = addExact(lo, e.minValue());
            hi = addExact(hi, e.maxValue());
            if (e.size > 1) {
                free[count++] = e;
                score += Math.log(e.size);
                choices += e.size;
                widest = max(widest, e.size);
                variance += (double) e.span() * e.span() * (e.size + 1) / (e.size - 1);
            }
        }
        pay(2 * count + 1, 0);
        score -= Math.log(1. + hi - lo);
    }

    boolean filter() {
        gather();
        if (target < lo || exact && target > hi) return false;
        if (count == 0 || !exact && target >= hi) return true;
        long room = subtractExact((long) target, lo), gap = exact ? subtractExact(hi, (long) target) : Long.MAX_VALUE;
        // A rough average expected number of surviving supports per value.
        // Under near-uniform mixing, deferring the dense pass saves more
        // work than proving every already-robust value has a support.
        // Bounds, fixed rows and all final constraints remain exact.
        // Avoid building a dense reachability bitmap for a sparse
        // numerical range. Deferred filtering keeps exact branching
        // and the original-coordinate verification.
        boolean dense = exact
                && (score > Math.log(max(1, widest) * Math.log(2. + choices))
                                        + 1.5 * (room - gap) * (double) (room - gap) / max(1., variance)
                        || (min(room, gap) >>> 6) > choices);
        if (!exact || count == 1 || room == 0 || gap == 0 || dense) {
            if (dense && exact) {
                pay(count, count);
                for (int i = 0; i < count; i++) pre[i + 1] = gcd(pre[i], free[i].stride);
            }
            int tail = 0;
            for (int i = count - 1; i >= 0; i--) {
                Edge e = free[i];
                int mod = 1;
                if (dense && exact) {
                    mod = gcd(pre[i], tail);
                    tail = gcd(tail, e.stride);
                    if (mod == 0) mod = 1;
                }
                if (mod == 1 && e.span() <= room && e.span() <= gap) continue;
                pay(e.size, e.size);
                for (int k = 0; k < e.size; k++)
                    if (e.value(k) - e.minValue() <= room && e.maxValue() - e.value(k) <= gap
                            && (mod == 1 || (room - (e.value(k) - e.minValue())) % mod == 0))
                        e.group.mark(e.support[e.possible[k]]);
                if (!e.group.trim()) return false;
            }
            return true;
        }
        int stride = 0;
        for (int i = 0; i < count && stride != 1; i++) stride = gcd(stride, free[i].stride);
        if (room % stride != 0) return false;
        boolean reverse = gap < room;
        int targetSum = toIntExact(min(room, gap) / stride);
        return filterSum(stride, targetSum, reverse);
    }

    int distance(Edge e, int k, boolean reverse, int stride) {
        return (reverse ? subtractExact(e.maxValue(), e.value(k)) : subtractExact(e.value(k), e.minValue())) / stride;
    }

    boolean filterSum(int stride, int total, boolean reverse) {
        int words = 1 + (total >>> 6);
        ensure(count, words);
        Arrays.fill(prefix[0], 0, words, 0L);
        prefix[0][0] = 1;
        for (int i = 0; i < count; i++) {
            Edge e = free[i];
            var next = prefix[i + 1];
            Arrays.fill(next, 0, words, 0L);
            pay(e.size, words);
            for (int k = 0; k < e.size; k++) {
                int delta = distance(e, k, reverse, stride);
                if (delta <= total) forward(prefix[i], next, delta, words);
            }
        }
        if ((prefix[count][total >>> 6] & (1L << total)) == 0) return false;
        Arrays.fill(suffix, 0, words, 0L);
        suffix[total >>> 6] = 1L << total;
        for (int i = count - 1; i >= 0; i--) {
            Edge e = free[i];
            Arrays.fill(scratch, 0, words, 0L);
            pay(e.size, words);
            boolean all = true;
            for (int k = 0; k < e.size; k++) {
                int delta = distance(e, k, reverse, stride);
                if (delta <= total && backward(suffix, scratch, prefix[i], delta, words)) {
                    if (!all) e.group.mark(e.support[e.possible[k]]);
                } else {
                    if (all)
                        for (int z = 0; z < k; z++) e.group.mark(e.support[e.possible[z]]);
                    all = false;
                }
            }
            if (!all && !e.group.trim()) return false;
            long[] swap = suffix;
            suffix = scratch;
            scratch = swap;
        }
        return true;
    }
}

void choose() {
    int depth = stack.size();
    depthMark = max(depthMark, depth);
    Row chosen = null;
    pay(0, constraints.length);
    for (Row r : constraints) {
        if (r.dirty) r.gather();
        if (r.count == 0 || !r.exact && r.hi <= r.target) continue;
        if (chosen == null || r.exact && !chosen.exact || r.exact == chosen.exact && r.score < chosen.score) chosen = r;
    }
    if (chosen == null) {
        pay(0, n);
        for (Group g : blocks) {
            var x = g.any();
            for (int i = 0; i < x.length; i++) assignment[g.vars[i]] = x[i];
        }
        stage = Stage.VERIFY;
        completed++;
        position = 0;
        return;
    }
    Edge branch = null;
    double cost = 0;
    double expected = 0;
    for (Edge e : chosen.edges) {
        expected += .5 * ((double) e.minValue() + e.maxValue());
        if (e.size > 1) {
            double merit = e.span() / (double) e.size;
            if (branch == null || merit > cost) {
                cost = merit;
                branch = e;
            }
        }
    }
    int k = branch.size;
    long bytes = 224L + 12L * k;
    claim(bytes);
    int[] choices = new int[k];
    double desired = .5 * ((double) branch.minValue() + branch.maxValue()) + (chosen.target - expected) / chosen.count;
    // Merge the two monotone tails around the desired contribution.
    // Stable ties prefer the smaller contribution, as in ascending order.
    int right = 0;
    while (right < k && branch.value(right) < desired) right++;
    int left = right - 1;
    pay(addExact(k, right), k);
    for (int i = 0; i < k; i++) {
        int at = right == k || left >= 0 && desired - branch.value(left) <= branch.value(right) - desired ? left--
                                                                                                          : right++;
        choices[i] = branch.possible[at];
    }
    // Prefer a reachable value with the largest number of live local states.
    // Break ties by the original balance order. All alternatives remain.
    if (chosen.exact && constraints.length < m - groupCount) {
        int best = 0, most = 0;
        long[] live = branch.group.live;
        for (int i = 0; i < k; i++) {
            long[] mask = branch.support[choices[i]];
            int count = 0;
            pay(multiplyExact(3, live.length), multiplyExact(2, live.length));
            for (int j = 0; j < live.length; j++) count += Long.bitCount(live[j] & mask[j]);
            if (count > most) {
                most = count;
                best = i;
            }
        }
        int first = choices[best];
        choices[best] = choices[0];
        choices[0] = first;
    }
    stack.push(new Choice(branch, choices, bytes));
    stage = Stage.TRY;
}
}
