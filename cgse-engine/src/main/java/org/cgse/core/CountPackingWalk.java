// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.Arrays;
import java.util.SplittableRandom;

/**
 * Repair a population by exchanging whole columns. Unlike the ordinary refill
 * each intermediate may overdraw several rows. Only the integer endpoint is
 * offered for replay. No move, price or tabu entry is a domain fact.
 */
final class CountPackingWalk implements AutoCloseable {
    // Hash collisions affect only the move ranking, never feasibility.
    private static final int HISTORY = 1 << 13;
    private final PlanningBudget budget;
    private final CountPackingPopulation.Member[] parents;
    private final int size, n, d, width, tenure;
    private final long[][] load;
    private final long[] value, bits, slack;
    private final long target;
    private final int[] columns, recent, blocked, offsets, order, opposite, lead;
    private final Integer[] rank;
    private final int[] incidence;
    private final CountPackingVolume.Prior prior;
    private final double[] freedom, penalty, scale, rate, pressure, forecast, score;
    private final double[][] vectors;
    private final SplittableRandom random;
    private final int radius, extent;
    private int steps, improve, expiry, candidate, mates, prefix;
    private int key, left, right, cursor, arithmetic, scans, round;
    private double gap, strongest, record, total;
    private long memory;
    private boolean found;

    private enum Stage { ROW, COLUMN, ORDER, START, PRICE, NEIGHBOR, APPLY, METRIC, DISTANCE, GRADIENT, SELECT }
    private Stage stage = Stage.ROW;
    private CountPackingPairs pairs;

    static long setupWork(int n, int size, int rows) {
        return (long) n * (size + 6L * (rows + 1) + 12);
    }

    static CountPackingWalk create(CountPackingPopulation.Member[] parents, int size, long[][] load, long[] value,
            long target, int[] columns, int[] byLoss, CountPackingVolume.Prior prior, PlanningBudget budget,
            long grant) {
        if (prior == null || size < 2 || parents[0].amount != null || grant <= 0) return null;
        int n = value.length, d = prior.price.length + 1;
        long bytes = 8192L + 24 + 132L * n + 8L * n * d + 128L * d + 4L * HISTORY;
        if (Math.min(grant, budget.remainingWork()) < setupWork(n, size, prior.price.length) || !budget.tryReserveSpare(bytes))
            return null;
        try {
            var walk = new CountPackingWalk(parents, size, load, value, target, columns, byLoss, prior, budget, bytes);
            bytes = 0;
            return walk;
        } finally {
            budget.release(bytes);
        }
    }

    private CountPackingWalk(CountPackingPopulation.Member[] parents, int size, long[][] load, long[] value,
            long target, int[] columns, int[] byLoss, CountPackingVolume.Prior prior, PlanningBudget budget,
            long bytes) {
        this.budget = budget;
        this.parents = parents;
        this.size = size;
        this.load = load;
        this.value = value;
        this.target = target;
        this.columns = columns;
        this.prior = prior;
        memory = bytes;
        d = prior.price.length + 1;
        n = value.length;
        width = Math.min(n, (int) Math.ceil(Math.sqrt(d)));
        random = new SplittableRandom(0x9e3779b97f4a7c15L ^ ((long) n << 32) ^ d);
        rank = new Integer[n];
        incidence = new int[n];
        recent = new int[HISTORY];
        offsets = new int[n];
        blocked = new int[n];
        bits = new long[parents[0].bits.length];
        slack = new long[d];
        lead = new int[width];
        opposite = new int[n];
        order = new int[d];
        freedom = new double[n];
        penalty = new double[n];
        scale = new double[d];
        rate = new double[d];
        forecast = new double[d];
        pressure = new double[d];
        score = new double[width];
        vectors = new double[n][d];
        gap = -target;
        for (int j = 0; j < n; j++) gap += prior.point[columns[j]] * value[j];
        double sum = 0.;
        int count = 0;
        for (int j : byLoss) {
            sum += prior.cost[columns[j]];
            if (sum > gap) break;
            ++count;
        }
        // The cumulative price is used for proposal density only. Every
        // disagreement and even unanimous exterior columns can still move.
        radius = Math.min(n, Math.max(2, (count + d + 1) / 2));
        extent = Math.min(n, 2 * radius);
        tenure = Math.max(2, width / 2);
        budget.wordOperations(4 * n, 2 * n);
    }

    // A different ranking for the paid tail. Earlier centers go to the
    // paired search first, including when this small matrix cannot fit.
    private Metric metric;
    boolean prepareMetric() {
        if (stage == Stage.ROW || stage == Stage.COLUMN || stage == Stage.ORDER || radius < 2) return false;
        stage = Stage.METRIC;
        return true;
    }

    /**
     * Hold the desired slack fixed for a short series of exchanges.
     * Let V_i denote a standardized column, z the stock slack and a the
     * desired slack. For dropping i and adding j, the change in squared
     * distance to a is g_i - g_j + D_ij with
     * g_k = 2 <z - a, V_k>, D_ij = ||V_i - V_j||^2.
     * After the exchange add D_jk - D_ik to each g_k. The omitted offset
     * is identical for all k and disappears in the next difference.
     * Price errors can only change proposal order. The actual exchange
     * always debits whole columns and tests every row in integers.
     */
    private final class Metric {
        final int period = (int) Math.ceil(Math.sqrt(radius));
        final double[] weight = new double[d], mean = new double[d];
        final double[] gradient = new double[radius];
        final double[][] distance = new double[radius][];
        int first = 1, second, changes;

        Metric() {
            distance[0] = new double[radius];
            for (int r = 0; r < d; r++) {
                // Invert the prior smoothing used by prepare(). A zero
                // price retains one parent's worth of influence.
                weight[r] = 1. / size + Math.max(0., 1.5 * rate[r] - .5);
                mean[r] = r == d - 1 ? 0. : Math.min(2., gap / (total * rate[r]));
            }
            arithmetic += 11 * d;
            scans += 3 * radius;
        }

        void build(long limit) {
            do {
                if (second == 0) {
                    distance[first] = new double[radius];
                    scans += radius;
                }
                double square = 0.;
                double[] u = vectors[rank[first]], v = vectors[rank[second]];
                for (int r = 0; r < d; r++) {
                    double a = u[r] - v[r];
                    square += weight[r] * a * a;
                }
                distance[first][second] = distance[second][first] = square;
                arithmetic += 4 * d + 2;
                if (++second == first) {
                    second = 0;
                    if (++first == radius) {
                        stage = Stage.START;
                        return;
                    }
                }
            } while (2L * arithmetic + scans < 4L * limit);
        }

        void refresh() {
            for (int r = 0; r < d; r++) {
                double z = -pressure[r];
                double floor = Math.max(.5 * mean[r], z);
                double aim = floor + .5 * (floor - z) + .8 * (mean[r] - floor);
                pressure[r] = 2. * weight[r] * (z - aim);
            }
            changes = 0;
            cursor = 0;
            arithmetic += 13 * d;
            stage = Stage.GRADIENT;
        }

        void rebase(long limit) {
            do {
                int u = rank[cursor];
                double dot = 0.;
                for (int r = 0; r < d; r++) dot += pressure[r] * vectors[u][r];
                gradient[cursor++] = dot;
                arithmetic += 2 * d + 3;
                if (cursor == radius) { stage = Stage.SELECT; return; }
            } while (arithmetic < 2 * limit);
        }

        void select() {
            boolean drop = (steps & 1) != 0;
            mates = prefix = 0;
            for (int j = 0; j < radius; j++) {
                int u = rank[j];
                if (blocked[u] > steps) continue;
                if (uses(u) != drop) opposite[mates++] = j;
                else shortlist(j, drop ? gradient[j] : -gradient[j], Math.min(width, 4));
            }
            left = right = -1;
            strongest = Double.MAX_VALUE;
            scans += 4 * radius;
            arithmetic += radius;
            for (int a = 0; a < prefix; a++) {
                int one = lead[a];
                int label = key ^ offsets[rank[one]];
                for (int b = 0; b < mates; b++) {
                    int other = opposite[b];
                    double loss = score[a] + (drop ? -gradient[other] : gradient[other]) + distance[one][other];
                    arithmetic += 3;
                    if (loss >= strongest) continue;
                    int last = recent[(label ^ offsets[rank[other]]) & (recent.length - 1)];
                    arithmetic += 3;
                    if (last != 0 && steps - last < radius) continue;
                    strongest = loss;
                    left = drop ? one : other;
                    right = drop ? other : one;
                }
            }
            if (left < 0) { stage = Stage.START; return; }
            if (++changes < period) {
                for (int j = 0; j < radius; j++) gradient[j] += distance[right][j] - distance[left][j];
                arithmetic += 2 * radius;
            }
            left = rank[left];
            right = rank[right];
            stage = Stage.APPLY;
        }
    }

    boolean advance(long grant) {
        long room = Math.min(grant, budget.remainingWork());
        long need = switch (stage) {
            case METRIC -> (long) radius * radius * (d + 2) + 4L * radius * d + 8L * n;
            case DISTANCE -> 3L * d + radius + 4;
            case GRADIENT -> 2L * d + 4;
            case SELECT -> 18L * radius + 32;
            case ROW -> 4L * n + 16;
            case COLUMN -> 2L * size + 24;
            case ORDER -> 8L * n + 6L * d;
            case START -> 3L * n + 4L * d;
            case PRICE -> 24L * extent + 24L * d + bits.length + 64;
            case NEIGHBOR -> 4L * d + 16;
            case APPLY -> 8L * d + 32;
        };
        if (room < need || !(gap > 0.) || !Double.isFinite(gap)) return true;
        budget.checkpoint();
        arithmetic = scans = 0;
        switch (stage) {
            case ROW -> row();
            case COLUMN -> column();
            case ORDER -> {
                prepare();
                pairs = CountPackingPairs.create(budget, load, value, target, rank, scale, radius, bits.length, room);
            }
            case METRIC -> {
                long bytes = 512L + radius * (40L + 8L * radius) + 16L * d;
                if (!budget.tryReserveSpare(bytes)) return true;
                memory += bytes;
                metric = new Metric();
                round = 0;
                stage = Stage.DISTANCE;
            }
            case START -> start();
            case DISTANCE -> metric.build(Math.min(CountPortfolioPolicy.MIN_QUANTUM, room - need));
            case GRADIENT -> metric.rebase(Math.min(CountPortfolioPolicy.MIN_QUANTUM, room - need));
            case SELECT -> metric.select();
            case PRICE -> price();
            case NEIGHBOR -> evaluate(Math.min(CountPortfolioPolicy.MIN_QUANTUM, room - need));
            case APPLY -> apply();
        }
        budget.wordOperations(arithmetic, scans);
        return found;
    }

    private void row() {
        int r = cursor++;
        double sum = 0, ss = 0;
        for (int j = 0; j < n; j++) {
            double x = r == d - 1 ? -value[j] : load[j][r];
            sum += x;
            ss += x * x;
        }
        double dev = Math.max(1., Math.sqrt(Math.max(0., ss / n - (sum / n) * (sum / n))));
        scale[r] = 1. / dev;
        total += rate[r] = dev * (r == d - 1 ? 1. : prior.price[r]);
        for (int j = 0; j < n; j++) vectors[j][r] = (r == d - 1 ? -value[j] : load[j][r]) * scale[r];
        arithmetic += 4 * n + 11;
        scans += 2 * n;
        if (cursor == d) {
            cursor = 0;
            stage = Stage.COLUMN;
        }
    }

    private void column() {
        int j = cursor++;
        rank[j] = j;
        offsets[j] = random.nextInt();
        int used = 0;
        for (int i = 0; i < size; i++)
            if ((parents[i].bits[j >>> 6] & (1L << j)) != 0) ++used;
        incidence[columns[j]] = used;
        double agreement = 2. * used / size - 1.;
        double x = prior.point[columns[j]], cost = prior.cost[columns[j]];
        penalty[j] = (x > .5 ? cost : -cost) * d / gap;
        double confidence = agreement * agreement * (2 * x - 1.);
        freedom[j] = confidence * confidence * Math.min(1., cost * n / (gap * d));
        arithmetic += size * 2 + 22;
        scans += size + 1;
        if (cursor == n) {
            cursor = 0;
            stage = Stage.ORDER;
        }
    }

    private void prepare() {
        Arrays.sort(rank, (a, b) -> {
            scans++;
            return Double.compare(freedom[a], freedom[b]);
        });
        for (int r = 0; r < d; r++) {
            rate[r] = (1. + 2. * d * rate[r] / total) / 3.;
        }
        arithmetic += 6 * d;
        stage = Stage.START;
    }

    private void start() {
        var parent = parents[round++ == 0 ? 0 : random.nextInt(size)];
        System.arraycopy(parent.bits, 0, bits, 0, bits.length);
        System.arraycopy(parent.free, 0, slack, 0, d - 1);
        slack[d - 1] = parent.gain - target;
        key = 0;
        for (int j = 0; j < n; j++)
            if (uses(j)) key ^= offsets[j];
        Arrays.fill(blocked, 0);
        record = Double.MAX_VALUE;
        if (metric != null) metric.changes = metric.period;
        expiry = steps + 2 * radius;
        improve = steps;
        arithmetic += 3 * n + 5;
        scans += n + d + bits.length;
        stage = Stage.PRICE;
    }

    private boolean uses(int j) { return (bits[j >>> 6] & (1L << j)) != 0; }

    private void price() {
        double loss = 0.;
        for (int r = 0; r < d; r++) {
            double e = pressure[r] = -slack[r] * scale[r];
            if (e > 0.) loss += rate[r] * e;
            if (metric != null) continue;
            forecast[r] = e > 0 ? e * rate[r] : e / rate[r];
            order[r] = r;
        }
        if (loss < record) {
            if (pairs != null) pairs.observe(bits, slack, loss, key);
            record = loss;
            improve = steps;
        }
        ++steps;
        recent[key & (recent.length - 1)] = steps;
        if (metric != null) {
            arithmetic += 4 * d + 4;
            if (metric.changes >= metric.period) metric.refresh();
            else stage = Stage.SELECT;
            return;
        }
        // Visit the three most urgent rows before the rest. Their tangent
        // ranks one end of a proposed exchange; the other end sees all rows.
        int cut = Math.min(3, d);
        for (int p = 0; p < cut; p++) {
            int high = p;
            for (int t = p + 1; t < d; t++)
                if (forecast[order[t]] > forecast[order[high]]) high = t;
            int r = order[p];
            order[p] = order[high];
            order[high] = r;
        }
        boolean drop = (steps & 1) != 0;
        // Periodically allow less uncertain columns to participate.
        int count = steps % width == 0 ? extent : radius;
        mates = prefix = 0;
        for (int t = 0; t < count; t++) {
            int u = rank[t];
            if (blocked[u] > steps) continue;
            if (uses(u) != drop) {
                opposite[mates++] = u;
                continue;
            }
            double h = -penalty[u];
            for (int j = 0; j < cut; j++) {
                int r = order[j];
                if (pressure[r] <= 0.) break;
                h += vectors[u][r] * rate[r] * pressure[r];
            }
            double weight = (drop ? -h : h) + random.nextDouble() * (loss + .15) / 4.;
            shortlist(u, weight, width);
        }
        arithmetic += 7 * d + 3 * count + 15 * (count - mates);
        scans += 5 * d + 3 * count;
        strongest = Double.MAX_VALUE;
        left = -1;
        right = -1;
        cursor = candidate = 0;
        stage = prefix == 0 || mates == 0 ? Stage.START : Stage.NEIGHBOR;
    }

    private void shortlist(int u, double weight, int keep) {
        int k = prefix;
        while (k > 0 && weight < score[k - 1]) {
            if (k < keep) {
                score[k] = score[k - 1];
                lead[k] = lead[k - 1];
            }
            k--;
            scans++;
        }
        if (k < keep) {
            lead[k] = u;
            score[k] = weight;
            if (prefix < keep) prefix++;
        }
    }

    // Evaluate only whole exchanges. The caller has already held back
    // the cost of one worst-case pair from the remaining grant.
    private void evaluate(long room) {
        int sign = (steps & 1) != 0 ? -1 : 1;
        do {
            int u = lead[candidate], v = opposite[cursor++];
            int last = recent[(key ^ offsets[u] ^ offsets[v]) & (recent.length - 1)];
            arithmetic += 6;
            // Reduced-cost loss of the exchange plus nonnegative
            // normalized deficits for the capacities and demand row.
            double cost = sign * (penalty[v] - penalty[u]);
            boolean eligible = cost < strongest && (last == 0 || steps - last >= radius);
            boolean clear = true;
            for (int j = 0; j < d; j++) {
                int r = order[j];
                double e = pressure[r] + sign * (vectors[u][r] - vectors[v][r]);
                arithmetic += 3;
                if (e <= 0) continue;
                clear = false;
                if (!eligible) break;
                cost += rate[r] * e * (.4 + e);
                arithmetic += 4;
                if (cost >= strongest) break;
            }
            // Recent-state hashes and prices may suppress a direction,
            // but never outrank an apparent solution. Recheck in integers.
            if (clear) {
                left = u;
                right = v;
                stage = Stage.APPLY;
                break;
            }
            if (eligible && cost < strongest) {
                strongest = cost;
                left = u;
                right = v;
            }
            if (cursor == mates) {
                if (++candidate == prefix) {
                    stage = Stage.APPLY;
                    break;
                }
                cursor = 0;
            }
        } while (2L * arithmetic + scans < 4L * room);
    }

    private void apply() {
        if (left < 0) {
            stage = Stage.START;
            return;
        }
        move(left);
        move(right);
        found = true;
        for (long v : slack)
            if (v < 0) {
                found = false;
                break;
            }
        scans += d;
        stage = steps >= expiry || steps - improve > radius ? Stage.START : Stage.PRICE;
    }

    private void move(int j) {
        int direction = uses(j) ? -1 : 1;
        bits[j >>> 6] ^= 1L << j;
        key ^= offsets[j];
        blocked[j] = steps + 1 + random.nextInt(tenure);
        slack[d - 1] += direction * value[j];
        for (int r = 0; r < d - 1; r++) slack[r] -= direction * load[j][r];
        arithmetic += 2 * d + 8;
    }

    // Read-only, in the original packing order. prepareMetric() is possible
    // only after every column's count has been collected.
    int[] incidence() { return incidence; }
    int population() { return size; }

    CountPackingPairs takePairs() {
        var pending = pairs;
        pairs = null;
        return pending;
    }

    boolean supply(CountPackingPopulation.Member out) {
        if (!found) return false;
        System.arraycopy(bits, 0, out.bits, 0, bits.length);
        System.arraycopy(slack, 0, out.free, 0, d - 1);
        out.gain = slack[d - 1] + target;
        budget.wordOperations(1, bits.length + d);
        return true;
    }

    @Override
    public void close() {
        if (pairs != null) pairs.close();
        budget.release(memory);
        memory = 0;
    }
}
