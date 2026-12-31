// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Reduced multi-valued decision diagram with exact residual-state subsumption. */
final class CountDecisionDiagram implements CountContinuation.WithProof {

    private record Node(List<BigInteger> residual, Node parent, int value) {}

    private static final class Stop extends RuntimeException {

        Stop() {
            super(null, null, false, false);
        }
    }

    private final List<ExactLinearProgram.Constraint> source;
    private List<ExactLinearProgram.Constraint> rows = new ArrayList<>();
    private BitSet support;
    private int cursor;
    private boolean projecting;
    private int active, widest;
    private int boundRow, upperValue;
    private boolean bounded;
    private boolean recordable;
    // Retain the partially read row across all three scans. Its sum
    // belongs to projection, root setup or witness verification in turn.
    private Iterator<Map.Entry<Integer, BigInteger>> terms;
    private BigInteger sum;
    private boolean marking;
    private int[] degrees;
    private BigInteger[] witness;
    private List<BigInteger> residual;
    private int edgesLeft, compared;
    private Iterator<Node> pending;
    private Node other;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private long stepStart;
    private int[] order, widths;
    private BigInteger[][] minimum, maximum, coefficients;
    private List<Node> frontier = new ArrayList<>();
    private final Map<List<BigInteger>, Node> next = new LinkedHashMap<>();
    private final List<List<List<BigInteger>>> proofLayers = new ArrayList<>();
    private int layer, parent, value, created, merged, subsumed;
    private long memory, work;
    private BigInteger[] counts;
    private boolean complete, infeasible;

    CountDecisionDiagram(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper, PlanningBudget budget) {
        this.source = rows;
        this.lower = lower;
        this.upper = upper;
        this.budget = budget;
        int n = lower.length;
        // Projection uses storage linear in the input. Only allocate dense
        // suffix tables for live rows and coordinates after box propagation.
        long scratch = 4096L + 32L * n + 16L * rows.size();
        if (n + (long) rows.size() > Integer.MAX_VALUE || !budget.tryReserve(scratch)) {
            complete = true;
            return;
        }
        memory = scratch;
        projecting = true;
        support = new BitSet(n);
        widths = new int[n];
    }

    private boolean readRow(ExactLinearProgram.Constraint row, BigInteger[] point) {
        if (terms == null) {
            sum = BigInteger.ZERO;
            terms = row.terms().entrySet().iterator();
        }
        while (terms.hasNext()) {
            if (!charge()) return false;
            var term = terms.next();
            int id = term.getKey();
            BigInteger a = term.getValue();
            // Projection uses the maximizing corner of the whole box.
            BigInteger value = point != null ? point[id] : a.signum() > 0 ? upper[id] : lower[id];
            if (value == null) throw new Stop();
            if (degrees != null) degrees[id]++;
            sum = sum.add(a.multiply(value));
        }
        terms = null;
        return true;
    }

    private boolean project() {
        for (; cursor < source.size(); cursor++) {
            var row = source.get(cursor);
            if (!marking) {
                if (terms == null && !charge()) return false;
                if (!readRow(row, null)) return false;
                if (sum.compareTo(row.upper()) <= 0) continue;
                marking = true;
                terms = row.terms().entrySet().iterator();
            }
            while (terms.hasNext()) {
                if (!charge()) return false;
                int id = terms.next().getKey();
                if (support.get(id) || lower[id].equals(upper[id])) continue;
                if (upper[id] == null) return complete = true;
                BigInteger width = upper[id].subtract(lower[id]);
                if (width.signum() < 0 || width.bitLength() > 31) return complete = true;
                widths[id] = width.intValue();
                widest = Math.max(widest, widths[id]);
                support.set(id);
                active++;
            }
            terms = null;
            marking = false;
            rows.add(row);
        }
        // Lift missing coordinates to their lower endpoint. Even an unused
        // column must have a nonempty domain for that lift to be legal.
        while (cursor - source.size() < lower.length) {
            if (!charge()) return false;
            int i = cursor++ - source.size();
            if (upper[i] != null && upper[i].compareTo(lower[i]) < 0) return complete = true;
        }
        if (rows.size() == source.size()) rows = source;
        if ((long) active * rows.size() > Integer.MAX_VALUE) return complete = true;
        reserve(2048L + 256L * (active + 1L) * rows.size());
        // The legacy Diagram codec and its independent replay verifier use
        // these ranges. Outside them solving remains valid, but an archive
        // must explicitly report an incomplete proof instead of invalid data.
        recordable = lower.length <= 16384 && rows.size() <= 512 && active <= 128 && widest <= 64;
        projecting = false;
        cursor = 0;
        return false;
    }

    private boolean prepared;

    private boolean prepare() {
        int n = active, m = rows.size();
        if (order == null) {
            if (degrees == null) {
                if (!charge()) return false;
                degrees = new int[lower.length];
                residual = new ArrayList<>(m);
            }
            // Compute the ordering and the residuals in the same walk.
            while (residual.size() < m) {
                var row = rows.get(residual.size());
                if (!readRow(row, lower)) return false;
                residual.add(row.upper().subtract(sum));
            }
            var ids = new ArrayList<Integer>();
            for (int i = 0; i < lower.length; i++) if (support.get(i)) ids.add(i);
            ids.sort(Comparator.<Integer>comparingInt(i -> -degrees[i]).thenComparingInt(i -> i));
            order = ids.stream().mapToInt(Integer::intValue).toArray();
            degrees = null;
            minimum = new BigInteger[n + 1][m];
            maximum = new BigInteger[n + 1][m];
            coefficients = new BigInteger[n][m];
            Arrays.fill(minimum[n], BigInteger.ZERO);
            Arrays.fill(maximum[n], BigInteger.ZERO);
        }
        while (cursor < n * m) {
            if (!charge()) return false;
            int at = n - 1 - cursor / m, r = cursor++ % m;
            BigInteger a = rows.get(r).terms().getOrDefault(order[at], BigInteger.ZERO);
            coefficients[at][r] = a;
            BigInteger extent = a.multiply(BigInteger.valueOf(widths[order[at]]));
            minimum[at][r] = minimum[at + 1][r].add(extent.min(BigInteger.ZERO));
            maximum[at][r] = maximum[at + 1][r].add(extent.max(BigInteger.ZERO));
        }
        var root = List.copyOf(residual);
        frontier.add(new Node(root, null, 0));
        if (recordable && budget.proofJournal() != null) proofLayers.add(List.of(root));
        residual = null;
        cursor = 0;
        prepared = true;
        return false;
    }

    public boolean step() {
        stepStart = work;
        if (complete) return true;
        try {
            budget.checkpoint();
            if (projecting) return project();
            if (!prepared) return prepare();
            if (layer == order.length) return verify();
            // Opening a group of transitions costs one unit only once,
            // even when the caller resumes with one unit at a time.
            if (edgesLeft == 0) {
                if (!charge()) return false;
                edgesLeft = 32;
            }
            while (edgesLeft > 0 && parent < frontier.size()) {
                Node previous = frontier.get(parent);
                if (!bounded && !bound(previous)) return false;
                if (value > upperValue) {
                    parent++;
                    value = 0;
                    bounded = false;
                    edgesLeft--;
                    continue;
                }
                if (residual == null) residual = new ArrayList<>();
                while (residual.size() < rows.size()) {
                    if (!charge()) return false;
                    int r = residual.size();
                    BigInteger b = previous.residual.get(r).subtract(coefficients[layer][r].multiply(BigInteger.valueOf(value)));
                    if (b.compareTo(minimum[layer + 1][r]) < 0) {
                        residual = null;
                        break;
                    }
                    residual.add(b.min(maximum[layer + 1][r]));
                }
                if (residual != null && !insert(previous)) return false;
                residual = null;
                edgesLeft--;
                if (value == upperValue) {
                    parent++;
                    value = 0;
                    bounded = false;
                } else value++;
            }
            if (parent == frontier.size()) {
                frontier = new ArrayList<>(next.values());
                next.clear();
                parent = value = edgesLeft = 0;
                layer++;
                if (frontier.size() > 65536) recordable = false;
                if (recordable && budget.proofJournal() != null)
                    proofLayers.add(frontier.stream().map(Node::residual).toList());
                // Closing the last edge and recording its proof are one transition.
                if (frontier.isEmpty()) {
                    infeasible = true;
                    return finish("proven_infeasible");
                }
            }
            return false;
        } catch (Stop stopped) {
            return finish("local_limit");
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    // A transition x must satisfy a*x + min(suffix) <= residual for
    // each row. Intersect these bounds while preserving the cursor across
    // turns. Binary coordinates use the ordinary edge scan directly.
    private boolean bound(Node node) {
        int width = widths[order[layer]];
        if (boundRow == 0) upperValue = width;
        if (width > 1) {
            while (boundRow < rows.size() && value <= upperValue) {
                if (!charge()) return false;
                int r = boundRow++;
                var a = coefficients[layer][r];
                var room = node.residual.get(r).subtract(minimum[layer + 1][r]);
                if (a.signum() >= 0 && room.signum() < 0) upperValue = -1;
                else if (a.signum() > 0) {
                    var high = room.divide(a);
                    if (high.bitLength() <= 31) upperValue = Math.min(upperValue, high.intValue());
                } else if (a.signum() < 0 && room.signum() < 0) {
                    var low = room.negate().subtract(BigInteger.ONE).divide(a.negate()).add(BigInteger.ONE);
                    if (low.bitLength() > 31) upperValue = -1;
                    else value = Math.max(value, low.intValue());
                }
            }
        }
        bounded = true;
        boundRow = 0;
        return true;
    }

    // Greater capacity on every row dominates the same suffix. The next
    // frontier is stable until this edge is completely checked.
    private boolean insert(Node previous) {
        if (pending == null) {
            if (next.containsKey(residual)) {
                merged++;
                return true;
            }
            if (next.size() <= 32) pending = next.values().iterator();
        }
        while (pending != null && (other != null || pending.hasNext())) {
            if (other == null) {
                other = pending.next();
                compared = 0;
            }
            while (compared < residual.size()) {
                if (!charge()) return false;
                int r = compared++;
                if (other.residual.get(r).compareTo(residual.get(r)) < 0) {
                    other = null;
                    break;
                }
            }
            if (other != null) {
                pending = null;
                other = null;
                subsumed++;
                return true;
            }
        }
        pending = null;
        reserve(160L + 96L * rows.size());
        created++;
        var key = List.copyOf(residual);
        next.put(key, new Node(key, previous, value));
        return true;
    }

    private boolean verify() {
        if (witness == null) {
            if (!charge()) return false;
            for (Node node : frontier) {
                if (node.residual.stream().anyMatch(v -> v.signum() < 0)) continue;
                witness = lower.clone();
                for (int at = layer - 1; at >= 0; at--) {
                    witness[order[at]] = witness[order[at]].add(BigInteger.valueOf(node.value));
                    node = node.parent;
                }
                break;
            }
            if (witness == null) {
                infeasible = true;
                return finish("proven_infeasible");
            }
        }
        while (cursor < source.size()) {
            var row = source.get(cursor);
            if (!readRow(row, witness)) return false;
            if (sum.compareTo(row.upper()) > 0) throw new IllegalStateException("Decision diagram witness violates original constraint");
            cursor++;
        }
        counts = witness;
        return finish("verified_witness");
    }

    private boolean finish(String detail) {
        if (infeasible) budget.exportProof(sink -> {
            if (!recordable || proofLayers.size() != layer + 1) {
                // Late attachment (or a disabled layer) omits part of the
                // replay. It does not invalidate the live frontier proof.
                sink.markIncomplete();
                return;
            }
            if (!sink.prepare(rows.size() + 3L * lower.length + created, 352L * rows.size())) return;
            // Keep the surviving inequalities and column ids verbatim.
            // An omitted free coordinate is absent from every such row.
            // Use a finite representative for its irrelevant unbounded domain.
            var high = upper.clone();
            var permutation = new ArrayList<Integer>(lower.length);
            for (int id : order) permutation.add(id);
            for (int i = 0; i < high.length; i++) if (!support.get(i)) {
                if (high[i] == null) high[i] = lower[i];
                permutation.add(i);
            }
            sink.add(new CountProof.Diagram(order.length == lower.length ? "integer_decision_diagram" : "integer_interval_diagram",
                    lower.length, rows.stream().map(CountProof::row).toList(), Arrays.asList(lower),
                    Arrays.asList(high), permutation, proofLayers));
        });
        complete = true;
        budget.note("count_mdd", detail + "; layer=" + layer + "; nodes=" + created + "; merged=" + merged + "; dominated=" + subsumed + "; work=" + work);
        return true;
    }

    private boolean charge() {
        if (work > stepStart && budget.yieldRequested()) return false;
        budget.check();
        work++;
        return true;
    }

    private void reserve(long bytes) {
        if (!budget.tryReserve(bytes)) throw new Stop();
        memory += bytes;
    }

    public BigInteger[] counts() {
        return counts == null ? null : counts.clone();
    }

    @Override
    public boolean infeasible() {
        return infeasible;
    }

    public long work() { return work; }
    // Growing a frontier is paid work, not evidence that a witness is nearer.
    // Reward completed layers rather than exponential state accumulation.
    public long progress() { return layer; }
    public boolean matches(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high) {
        return source.equals(rows) && Arrays.equals(lower, low) && Arrays.equals(upper, high);
    }
    @Override
    public void close() {
        complete = true;
        terms = null;
        pending = null;
        other = null;
        degrees = null;
        residual = null;
        witness = null;
        minimum = maximum = coefficients = null;
        frontier.clear();
        next.clear();
        proofLayers.clear();
        budget.release(memory);
        memory = 0;
    }
}
