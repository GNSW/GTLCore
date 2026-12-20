// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.BitSet;

import static java.math.BigInteger.ZERO;

/**
 * Residual transshipment above mandatory counts. A vertex is a material;
 * an arc points from the material being requested to its supplier. One
 * additional firing moves one normalized unit of debt along that arc.
 * Reverse arcs can move at most the amount already assigned. Failure to
 * route a proposed split says nothing about the original model.
 *
 * The owner reserves storage and charges each step, including retries.
 */
final class CountStockFlow {
    private enum Phase { NORMALIZE, SPREAD, CIRCUITS, ROUTE, NARROW, RESTART, DISTRIBUTE, FREEZE, RESTORE, SETTLE }
    private record Arc(int to, int column, boolean forward, Arc next) {}
    private record Deposit(int column, BigInteger output, BigInteger credit) {}
    private record Port(int raw, BigInteger cost, BigInteger demand) {}

    private final int[] rows, height, population, degrees;
    private final int[] regions;
    private int components;
    private final Arc[] first, cursor;
    private final Deposit[] deposits;
    private final Port[] ports;
    private final BigInteger[] flow, balance, scale, start, invoice;
    private final ArrayDeque<Integer> debts = new ArrayDeque<>();
    private final int source;
    private Phase phase = Phase.NORMALIZE;
    private int count, index, active = -1, cut, terminals, purchases;
    private int supplier = -1;
    private BigInteger total = ZERO;
    // A dual witness is a set of rows with no arc leaving it. Its negated
    // original balance sum is a lower bound in normalized units. Do not
    // combine different cuts: they can include the same terminal.
    private BigInteger minUnits = ZERO, purchasedUnits = ZERO;
    private boolean free, circuit = true, bipartite = true, failed, exact = true;
    private Ring ring;
    private final BitSet excluded = new BitSet();
    private CutAllocation allocation;
    private boolean frozen;

    CountStockFlow(int materials, int variables) {
        source = materials;
        regions = new int[source];
        rows = new int[materials];
        degrees = new int[materials];
        height = new int[materials + 1];
        population = new int[materials + 2];
        first = new Arc[materials];
        cursor = new Arc[materials];
        deposits = new Deposit[materials];
        ports = new Port[materials];
        flow = new BigInteger[variables];
        balance = new BigInteger[materials];
        start = new BigInteger[materials];
        scale = new BigInteger[materials];
        invoice = new BigInteger[materials];
    }

    BigInteger assigned(int id) { return flow[id]; }
    boolean failed() { return failed; }
    BigInteger purchased(int row) { return invoice[row] == null ? ZERO : invoice[row]; }
    boolean purchased() { return purchases > 0; }
    // In a multi-port settlement, a converter can overshoot its requested
    // number of normalized units. Only shortcut validation of dominance when
    // every bought lot is tight, or when one raw alone had to cover the sum.
    int tightPurchases() { return exact || purchases == 1 ? purchases : 0; }

    void include(int row, BigInteger amount) {
        rows[count++] = row;
        components++;
        balance[row] = amount;
    }

    void debit(int row, BigInteger term, BigInteger paid) {
        balance[row] = CountBounds.addProduct(balance[row], term.negate(), paid);
    }

    // A dedicated raw-stock converter can be eliminated exactly. Return
    // excess capacity to stock by reconstructing only the runs actually used.
    void deposit(int row, int id, BigInteger output, BigInteger lots) {
        deposits[row] = new Deposit(id, output, lots.multiply(output));
    }

    void terminal(int row, int raw, BigInteger cost, BigInteger demand) {
        if (demand.signum() <= 0) ports[row] = new Port(raw, cost, demand);
    }

    boolean link(int row, BigInteger output, int id, int other, BigInteger input) {
        if (!arc(row, other, id, output, true)) return false;
        if (other == source) free = true;
        else {
            if (!arc(other, row, id, input, false)) return false;
            if (join(regions, row, other)) components--;
        }
        flow[id] = ZERO;
        return true;
    }

    // Disjoint sets for both the original graph and a frozen cut.
    // Positive links are one-based. Non-positive values are root ranks.
    private static int root(int[] parent, int v) {
        while (parent[v] > 0) {
            int p = parent[v] - 1;
            if (parent[p] > 0) parent[v] = parent[p];
            v = p;
        }
        return v;
    }

    private static boolean join(int[] parent, int u, int v) {
        int a = root(parent, u), b = root(parent, v);
        if (a == b) return false;
        if (parent[a] > parent[b]) {
            int tmp = a;
            a = b;
            b = tmp;
        }
        if (parent[a] == parent[b]) parent[a]--;
        parent[b] = a + 1;
        return true;
    }

    private boolean arc(int row, int to, int id, BigInteger unit, boolean forward) {
        if (scale[row] != null && !scale[row].equals(unit)) return false;
        scale[row] = unit;
        if (first[row] != null && first[row].forward() != forward) bipartite = false;
        first[row] = new Arc(to, id, forward, first[row]);
        degrees[row]++;
        return true;
    }

    boolean step() {
        return switch (phase) {
            case NORMALIZE -> normalize();
            case SPREAD -> spread();
            case CIRCUITS -> ring.step();
            case ROUTE -> push();
            case NARROW -> restrict();
            case RESTART -> restart();
            case DISTRIBUTE -> allocation.step();
            case FREEZE -> freeze();
            case RESTORE -> restore();
            case SETTLE -> settle();
        };
    }

    private boolean fail() {
        // An interval assignment can fail when some stock on a circuit
        // must stay idle. Undo the partial assignment before ordinary flow.
        if (phase == Phase.CIRCUITS && terminals > 0) {
            phase = Phase.RESTORE;
            ring = null;
            index = 0;
            supplier = -1;
            return false;
        }
        failed = true;
        return true;
    }

    private boolean restore() {
        if (index == count) {
            index = 0;
            phase = bipartite && !free ? Phase.SPREAD : Phase.ROUTE;
            return false;
        }
        int v = rows[index++];
        balance[v] = start[v];
        cursor[v] = first[v];
        if (degrees[v] == 2) flow[first[v].column()] = flow[first[v].next().column()] = ZERO;
        return false;
    }

    // Later discharges may reuse the same numeric height. Mark only
    // the vertices stranded at the instant the gap appeared.
    private boolean freeze() {
        if (index == count) {
            phase = Phase.ROUTE;
            index = 0;
            return false;
        }
        int v = rows[index++];
        if (height[v] >= cut && height[v] <= count) {
            population[height[v]] = 0;
            height[v] = count + 1;
        }
        return false;
    }

    private boolean normalize() {
        if (index < count) {
            int v = rows[index];
            var unit = scale[v];
            if (unit == null) return fail();
            var available = balance[v];
            var lot = deposits[v];
            if (lot != null) available = available.add(lot.credit());
            var div = available.divideAndRemainder(unit);
            var net = div[1].signum() < 0 ? div[0].subtract(BigInteger.ONE) : div[0];
            if (lot != null) deposits[v] = new Deposit(lot.column(), lot.output(),
                    net.multiply(unit).subtract(balance[v]));
            balance[v] = start[v] = net;
            total = total.add(net);
            if (ports[v] != null) {
                prefer(v);
                // Start each connected circuit at a port when one exists.
                rows[index] = rows[terminals];
                rows[terminals++] = v;
            }
            if (first[v].forward() ? net.signum() >= 0 : net.signum() < 0) bipartite = false;
            if (net.signum() < 0) {
                debts.add(v);
                // Keep the two-choice subgraph: these demands have no
                // third producer, even if their stocks serve other demands.
                if (bipartite && !free && degrees[v] == 2) {
                    if (pairs == null) {
                        pairs = new Arc[source];
                        starts = new int[count];
                    }
                    pairs[v] = first[v];
                    for (Arc a = first[v]; a != null; a = a.next()) {
                        int u = a.to();
                        if (pairs[u] != null && pairs[u].next() == null) starts[candidates++] = u;
                        pairs[u] = new Arc(v, a.column(), false, pairs[u]);
                    }
                }
            }
            if (net.signum() <= 0) {
                height[v] = bipartite && net.signum() == 0 && !first[v].forward() ? 2 : 1;
                population[height[v]]++;
            }
            cursor[v] = first[v];
            circuit &= degrees[v] == 2;
            index++;
            return false;
        }
        if (count == 0) return fail();
        index = 0;
        if (!free && total.signum() < 0) minUnits = total.negate();
        // For a connected aggregate shortage try one import first.
        // With disconnected or seemingly funded demand, spend reachable
        // local stock first so one area's excess cannot hide another's cut.
        boolean spreadStock = bipartite && !free && (total.signum() >= 0 || components > 1) && terminals != 0;
        if (circuit && !free && total.signum() <= 0) {
            phase = Phase.CIRCUITS;
            ring = new Ring();
        } else if (spreadStock && candidates > 0) {
            phase = Phase.CIRCUITS;
            supplier = -1;
            ring = new Ring(pairs);
        } else {
            phase = spreadStock ? Phase.SPREAD : Phase.ROUTE;
            if (!free && total.signum() < 0 && !spreadStock) {
                if (supplier < 0) return fail();
                balance[supplier] = balance[supplier].subtract(total);
                if (height[supplier] != 0) {
                    population[height[supplier]]--;
                    height[supplier] = 0;
                }
            } else supplier = -1;
        }
        return false;
    }

    private int candidates;
    private int[] starts;
    private Arc[] pairs;
    private Arc opening;
    private int remaining, owner;

    // Split an opening stock over the requests it can serve to reduce
    // long chains of displacements. All assignments are reversible.
    private boolean spread() {
        if (opening == null) {
            if (index == count) {
                index = 0;
                phase = Phase.ROUTE;
                return false;
            }
            int v = rows[index++];
            if (first[v].forward() || balance[v].signum() == 0) return false;
            opening = first[v];
            owner = v;
            remaining = degrees[v];
        }
        int w = opening.to();
        if (balance[owner].signum() > 0 && balance[w].signum() < 0) {
            BigInteger sent = (remaining == 1 ? balance[owner] :
                    balance[owner].divide(BigInteger.valueOf(remaining))).min(balance[w].negate());
            if (sent.signum() > 0) {
                flow[opening.column()] = sent;
                balance[owner] = balance[owner].subtract(sent);
                balance[w] = balance[w].add(sent);
                if (balance[owner].signum() == 0) {
                    height[owner] = 2;
                    population[2]++;
                }
            }
        }
        remaining--;
        opening = opening.next();
        return false;
    }

    private void prefer(int v) {
        if (supplier < 0 || degrees[v] > degrees[supplier]) supplier = v;
    }

    // A negative normalized sum is a necessary purchase in a closed
    // network: each extra internal firing contributes +1 and -1. Restore
    // physical terminal units including the original remainder and lot size.
    private boolean supply(int v, BigInteger units) {
        var port = ports[v];
        if (port == null) return fail();
        var lot = deposits[v];
        var value = units.multiply(scale[v]);
        BigInteger paid;
        if (lot == null) {
            paid = start[v].multiply(scale[v]).add(value).add(port.demand());
        } else {
            var credit = lot.credit().add(value);
            var runs = CheckedAmounts.ceilDiv(credit, lot.output());
            paid = runs.multiply(port.cost()).add(port.demand());
            if (runs.multiply(lot.output()).subtract(credit).compareTo(scale[v]) >= 0) exact = false;
            deposits[v] = new Deposit(lot.column(), lot.output(), credit);
        }
        if (paid.signum() <= 0) return fail();
        if (invoice[port.raw()] != null) return fail();
        purchasedUnits = purchasedUnits.add(units);
        invoice[port.raw()] = paid;
        purchases++;
        return false;
    }

    private boolean settle() {
        if (index == count) {
            // A proposed split alone is never a shortage certificate.
            if (!purchasedUnits.equals(minUnits)) return fail();
            return true;
        }
        int v = rows[index++];
        if (balance[v].signum() < 0) {
            if (supply(v, balance[v].negate())) return true;
            balance[v] = ZERO;
        }
        if (v == supplier && supply(v, total.negate())) return true;
        if (allocation != null && allocation.imports[v] != null && supply(v, allocation.imports[v])) return true;
        var lot = deposits[v];
        if (lot != null) {
            var needed = lot.credit().subtract(balance[v].multiply(scale[v]));
            flow[lot.column()] = needed.signum() > 0 ? CheckedAmounts.ceilDiv(needed, lot.output()) : ZERO;
        }
        return false;
    }

    /**
     * Split a closed deficit cut into weak components. Each needs its own
     * imports. A failed provisional import can leave credit on the wrong
     * side of the next cut. Reassign that purchase to an untried supplier
     * in the same component before opening another bill. No routing
     * heuristic contributes to the independently checked lower bound.
     */
    private final class CutAllocation {
        private final BigInteger[] imports = new BigInteger[source];
        private final int[] parent = new int[source], order = new int[count];
        private final int[] candidate = new int[source];
        private final BigInteger[] due = new BigInteger[source];
        private final BigInteger[] room = new BigInteger[source];
        private final int[] only = new int[source];
        private final int[] origin = new int[source], unused = new int[source], retry = new int[source];
        private final BitSet tried = new BitSet();
        private BigInteger deficit = ZERO;
        private boolean rescan;
        private int length, select, settle;
        private int at;
        private Arc scan;

        private void include(int v) {
            if (parent[v] != 0) return;
            parent[v] = -1;
            order[length++] = v;
            room[v] = start[v].negate();
        }

        private boolean payDirectly(int u) {
            if (ports[u] != null && imports[u] == null) {
                imports[u] = balance[u].negate();
                balance[u] = ZERO;
                return true;
            }
            var a = first[u];
            if (a.forward() && ports[a.to()] != null && imports[a.to()] == null) {
                var add = balance[u].negate();
                flow[a.column()] = flow[a.column()].add(add);
                imports[a.to()] = add;
                balance[u] = ZERO;
                return true;
            }
            return false;
        }

        boolean step() {
            if (scan != null) {
                if (scan.forward()) {
                    int v = scan.to();
                    // Recheck closure against every supplier, including the
                    // unbounded source. Heights merely propose a cut.
                    if (v == source || height[v] <= count) return fail();
                    include(v);
                    join(parent, at, v);
                    room[v] = room[v].subtract(start[at]);
                }
                scan = scan.next();
                return false;
            }
            if (index < count) {
                int v = rows[index++];
                population[height[v]] = 0;
                if (height[v] > count) {
                    if (balance[v].signum() > 0) return fail();
                    deficit = deficit.subtract(start[v]);
                    include(v);
                    if (!bipartite || first[v].forward()) {
                        at = v;
                        scan = first[v];
                    }
                } else if (balance[v].signum() < 0) {
                    return fail();
                } else if (balance[v].signum() > 0 && imports[v] != null) {
                    imports[v] = imports[v].subtract(balance[v]);
                    if (imports[v].signum() <= 0) return fail();
                    if (origin[v] != 0) unused[origin[v] - 1] = v + 1;
                    balance[v] = ZERO;
                }
                return false;
            }
            if (select < length) {
                choose(order[select++]);
                return false;
            }
            if (settle < length) return assign(order[settle++]);
            minUnits = minUnits.max(deficit);
            deficit = ZERO;
            index = select = settle = length = 0;
            frozen = false;
            phase = rescan ? Phase.RESTART : Phase.SETTLE;
            rescan = false;
            return false;
        }

        private void choose(int v) {
            int key = root(parent, v);
            if (origin[v] == 0) origin[v] = key + 1;
            if (due[key] == null) {
                due[key] = ZERO;
                candidate[key] = retry[key] = only[key] = -1;
            }
            if (balance[v].signum() < 0) {
                only[key] = only[key] == -1 ? v : -2;
                due[key] = due[key].subtract(balance[v]);
            }
            if (ports[v] != null && imports[v] == null) {
                // Favor terminals with room to absorb additional demand.
                if (candidate[key] < 0 || room[v].compareTo(room[candidate[key]]) > 0) candidate[key] = v;
                if (!tried.get(v) && (retry[key] < 0 || room[v].compareTo(room[retry[key]]) > 0))
                    retry[key] = v;
            }
        }

        private boolean assign(int key) {
            parent[key] = 0;
            BigInteger need = due[key];
            due[key] = null;
            if (need == null || need.signum() == 0) return false;
            int v = candidate[key];
            if (v < 0 || need.signum() < 0) return fail();
            int family = origin[v] - 1;
            int old = unused[family] - 1;
            unused[family] = 0;
            if (old >= 0 && retry[key] >= 0 && origin[retry[key]] == family + 1) {
                v = retry[key];
                need = need.add(imports[old]);
                balance[old] = balance[old].subtract(imports[old]);
                imports[old] = null;
            } else if (only[key] >= 0 && payDirectly(only[key])) return false;
            tried.set(v);
            rescan = true;
            imports[v] = need;
            balance[v] = balance[v].add(need);
            return false;
        }
    }

    private boolean push() {
        if (active < 0) {
            if (debts.isEmpty()) {
                if (!frozen) phase = Phase.SETTLE;
                else phase = Phase.DISTRIBUTE;
                return false;
            }
            active = debts.removeFirst();
            if (balance[active].signum() >= 0) { active = -1; return false; }
            if (height[active] > count) { active = -1; return false; }
        }
        int v = active;
        var edge = cursor[v];
        if (edge == null) return relabel(v);
        int w = edge.to(), id = edge.column();
        if (height[v] != height[w] + 1 || !edge.forward() && flow[id].signum() == 0) {
            cursor[v] = edge.next();
            if (cursor[v] == null) return relabel(v);
            return false;
        }
        var sent = balance[v].negate();
        if (!edge.forward()) sent = sent.min(flow[id]);
        if (w != source) {
            var old = balance[w];
            if (old.signum() > 0) sent = sent.min(old);
            balance[w] = old.subtract(sent);
            if (old.signum() > 0 && balance[w].signum() == 0) {
                height[w] = bipartite ? 2 : 1;
                population[height[w]]++;
            }
            if (old.signum() >= 0 && balance[w].signum() < 0) debts.add(w);
        }
        flow[id] = edge.forward() ? flow[id].add(sent) : flow[id].subtract(sent);
        balance[v] = balance[v].add(sent);
        if (balance[v].signum() == 0) active = -1;
        if (height[v] != height[w] + 1 || !edge.forward() && flow[id].signum() == 0) cursor[v] = edge.next();
        return active >= 0 && cursor[v] == null && relabel(v);
    }

    private boolean relabel(int v) {
        if (--population[height[v]] == 0) {
            if (supplier < 0) {
                if (terminals == 0) return fail();
                if (allocation == null) allocation = new CutAllocation();
                cut = height[v];
                frozen = true;
                phase = Phase.FREEZE;
                active = -1;
                return false;
            }
            cut = height[supplier] >= height[v] ? count + 1 : height[v];
            balance[supplier] = balance[supplier].add(total);
            active = supplier = -1;
            phase = Phase.NARROW;
            return false;
        }
        // In a pure demand/stock graph every residual path to slack
        // alternates, so the next possible distance has the same parity.
        height[v] += bipartite ? 2 : 1;
        if (height[v] > count) return fail();
        population[height[v]]++;
        cursor[v] = first[v];
        return false;
    }

    // No residual arc leaves the high side of a height gap. A single
    // extra supplier must be on this side. Keep the flow and intersect
    // cuts until a supplier works or the intersection becomes empty.
    private boolean restrict() {
        if (!debts.isEmpty()) { debts.removeFirst(); return false; }
        if (index < count) {
            int v = rows[index++];
            population[height[v]] = 0;
            if (height[v] < cut) excluded.set(v);
            if (ports[v] != null && !excluded.get(v)) prefer(v);
            return false;
        }
        if (supplier < 0) allocation = new CutAllocation();
        else balance[supplier] = balance[supplier].subtract(total);
        index = 0;
        phase = Phase.RESTART;
        return false;
    }

    private boolean restart() {
        if (index < count) {
            int v = rows[index++];
            cursor[v] = first[v];
            height[v] = balance[v].signum() > 0 ? 0 : bipartite && !first[v].forward() ? 2 : 1;
            population[height[v]]++;
            if (balance[v].signum() < 0) debts.add(v);
            return false;
        }
        index = 0;
        phase = Phase.ROUTE;
        return false;
    }

    /**
     * A closed degree-two component with all stock spent is an interval
     * problem. Walk it once. Write h[i] for cumulative debt and z[i] for
     * cumulative purchases plus a free circulation. The unsigned flow on
     * edge i is h[i]-z[i] in the forward direction, z[i]-h[i] otherwise.
     * Thus each edge gives one bound on z; it can rise only at ports.
     */
    private final class Ring {
        private final int[] vertex = new int[count];
        private final Arc[] path = new Arc[count];
        private final BigInteger[] debt = new BigInteger[count];
        private final BigInteger[] low = new BigInteger[count], high = new BigInteger[count];
        private final Arc[] adjacency;
        private final BitSet complete = new BitSet(), seen = new BitSet();
        private BigInteger deficit = ZERO;
        private boolean commit;

        private Ring() { adjacency = first; }
        private Ring(Arc[] adjacency) { this.adjacency = adjacency; }

        private boolean publish() {
            int v = complete.nextSetBit(index);
            if (v < 0) {
                phase = Phase.SPREAD;
                index = 0;
                ring = null;
                return false;
            }
            index = v + 1;
            if (height[v] != 0) population[height[v]]--;
            height[v] = count + 1;
            if (balance[v].signum() < 0) {
                if (allocation == null) allocation = new CutAllocation();
                allocation.imports[v] = balance[v].negate();
                balance[v] = ZERO;
            }
            return false;
        }

        private int at = -1, length, reverse, single, replay, price;
        private BigInteger sum, lower, upper, last, level, required;

        boolean step() {
            if (commit) return publish();
            if (level != null) return assign();
            if (reverse > 0) return placement();
            if (at < 0) {
                if (index == (adjacency == first ? count : candidates)) {
                    index = 0;
                    supplier = -1;
                    // The accepted components are disjoint. Every demand
                    // on a partial circuit has exactly its two ring arcs,
                    // and the alternating stock vertices have no suppliers.
                    minUnits = minUnits.max(deficit);
                    if (adjacency != first) {
                        commit = true;
                        return false;
                    }
                    phase = Phase.SETTLE;
                    return false;
                }
                int v = (adjacency == first ? rows : starts)[index++];
                if (seen.get(v)) return false;
                at = v;
                sum = ZERO;
                lower = upper = null;
                price = length = replay = 0;
                single = -1;
            }
            Arc arc = adjacency[at];
            if (arc == null || arc.next() == null || arc.next().next() != null || seen.get(at)) {
                at = -1;
                return false;
            }
            if (length > 0 && arc.column() == path[length - 1].column()) arc = arc.next();
            seen.set(at);
            vertex[length] = at;
            path[length] = arc;
            sum = sum.subtract(balance[at]);
            debt[length] = sum;
            low[length] = lower;
            high[length++] = upper;
            if (arc.forward()) { price++; upper = min(upper, sum); }
            else { price--; lower = max(lower, sum); }
            at = arc.to();
            if (at != vertex[0]) return false;
            if (sum.signum() < 0 && adjacency != first) {
                at = -1;
                return false;
            }
            if (sum.signum() < 0) return fail();
            if (sum.signum() == 0) {
                if (empty(lower, upper)) return fail();
                level = price >= 0 ? upper : lower;
                last = level;
            } else {
                if (ports[at] == null || lower == null) return fail();
                last = lower;
                reverse = length;
                lower = upper = required = null;
            }
            return false;
        }

        // Check every possible single purchase in linear time by intersecting
        // the prefix interval and the shifted suffix. Also compute the lower
        // bound up to the next port and the strongest remaining upper bound.
        private boolean placement() {
            int i = --reverse;
            if (path[i].forward()) upper = min(upper, debt[i]);
            else {
                lower = max(lower, debt[i]);
                required = max(required, debt[i]);
            }
            if (ports[vertex[i]] != null) {
                var lo = max(low[i], lower == null ? null : lower.subtract(sum));
                var hi = min(high[i], upper == null ? null : upper.subtract(sum));
                if (!empty(lo, hi)) {
                    single = i;
                    level = price >= 0 ? hi : lo;
                    last = level.add(sum);
                    return false;
                }
                low[i] = required;
                high[i] = min(upper, last);
                required = null;
            }
            // The wrap forces the starting level to be at least last - sum.
            if (reverse == 0) level = last.subtract(sum);
            return false;
        }

        private boolean assign() {
            int i = replay++, v = vertex[i];
            complete.set(v);
            balance[v] = ZERO;
            if (sum.signum() > 0 && ports[v] != null) {
                // If a split is necessary, postpone a purchase until the
                // next segment needs it. Cover as many later segments as
                // possible without exceeding a remaining upper bound.
                var next = level;
                if (single == i) next = last;
                else if (single < 0 && low[i] != null && low[i].compareTo(level) > 0) next = high[i];
                if (next.compareTo(level) < 0) return fail();
                if (!next.equals(level)) balance[v] = level.subtract(next);
                level = next;
            }
            var runs = path[i].forward() ? debt[i].subtract(level) : level.subtract(debt[i]);
            if (runs.signum() < 0) return fail();
            flow[path[i].column()] = runs;
            if (replay == length) {
                if (!level.equals(last)) return fail();
                deficit = deficit.add(sum);
                at = -1;
                level = null;
                reverse = 0;
            }
            return false;
        }

        private boolean empty(BigInteger lo, BigInteger hi) {
            return lo != null && hi != null && lo.compareTo(hi) > 0;
        }

        private BigInteger min(BigInteger a, BigInteger b) {
            return a == null ? b : b == null ? a : a.min(b);
        }

        private BigInteger max(BigInteger a, BigInteger b) {
            return a == null ? b : b == null ? a : a.max(b);
        }
    }
}
