// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;

/** A steady-state population on the capacitated columns of a count view.
 * Prices guide repair only. No bound, conflict or exhaustion is exported. */
final class CountPackingPopulation implements CountContinuation {
    // Use the number of parent pairs as a restart horizon, independent
    // of model work. Launch peers sooner if each active parent has had
    // a mutation opportunity for each column without improving.
    private static final int BREADTH = 100;
    private static final long EPOCH = (long) BREADTH * BREADTH;

    private final CountPackingStructure structure;
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    private long work, improvements;
    private BigInteger[] counts;
    private final PlanningBudget budget;
    private long memory;
    private final SplittableRandom random;
    private final int n, m, words, coverage;
    private final int[] order, shuffle;
    private final long[][] load;
    private final long[] value, capacity, span;
    private final long target;
    private final int bins;
    private final long[] pitch;
    private final long[][] feasible;
    private final Member[] pool;
    // A verified exchange may arrive halfway through a live chromosome.
    private final Member endpoint;
    private Member child;
    private long restart;
    private int size, arithmetic, scans;
    private long best, iterations, improvedAt;
    private final double[] relaxed;
    private CountPackingVolume.Prior prior;
    private CountPackingVolume ordered, volume;
    private long nextEpoch = EPOCH, shuffles;
    private enum Service { CROSS, ORDERED, SAMPLE, WALK, RANKED, PAIRS, DIAGRAM, CONSENSUS, SECTION }
    private final AnytimeQueue services;
    private final int[] byLoss;

    // Keep a detached set of promising parents. It may be visited while
    // the ordinary crossover, or its conditional sampler, is suspended.
    private Member[] parked;
    private long parkedBytes;
    private CountPackingSection section;
    private CountPackingWalk walk, rankedWalk;
    private CountPackingPairs pairs;
    private AnytimeQueue.Ticket pairTicket;
    private boolean published, joined, launched, exchanged, rotate;
    private CountPackingDiagram diagram;
    private CountPackingConsensus consensus;

    // Preserve the correlations which a population restart discards.
    private void saveParents() {
        long bytes = 64L + size * (112L + 8L * (m + words));
        int scans = size * (m + words + 2);
        if (!budget.tryReserveSpare(bytes)) return;
        parkedBytes = bytes;
        memory += bytes;
        budget.wordOperations(0, scans);
        parked = new Member[size];
        for (int j = 0; j < size; j++) {
            Member out = parked[j] = new Member();
            out.gain = pool[j].gain;
            System.arraycopy(pool[j].bits, 0, out.bits, 0, words);
            System.arraycopy(pool[j].free, 0, out.free, 0, m);
        }
    }

    private void releaseParents() {
        if (rankedWalk != null) { rankedWalk.close(); rankedWalk = null; }
        if (walk != null) {
            walk.close();
            walk = null;
        }
        parked = null;
        budget.release(parkedBytes);
        memory -= parkedBytes;
        parkedBytes = 0;
    }

    private void launch() {
        launched = true;
        // The LP order has its own conditional tables and random stream.
        // A shuffle must not discard that cursor at a generation boundary.
        ordered = CountPackingVolume.create(structure, prior, budget, 0);
        if (ordered != null) services.add(Service.ORDERED);
        startSample();
        if (size < 2) return;
        saveParents();
        if (parked == null) return;
        walk = CountPackingWalk.create(parked, parked.length, load, value, target, order, byLoss, prior, budget);
        if (walk == null) releaseParents();
        else services.add(Service.WALK);
    }

    private void startSample() {
        rotate = false;
        // The low bit selects shuffled order. The remaining bits name its stream.
        volume = CountPackingVolume.create(structure, prior, budget, (shuffles++ << 1) | 1);
        if (volume != null) services.add(Service.SAMPLE);
    }

    private boolean sample() {
        if (!volume.advance() && !(rotate && volume.canRotate())) return false;
        counts = volume.result();
        volume.close();
        volume = null;
        if (counts == null && rotate) startSample();
        return true;
    }

    // All descendants use detached data. The metric may finish before the
    // diagram. Retain the snapshot until the latter has consumed dissent.
    private boolean exchange() {
        boolean done = walk.advance(pairs);
        if (!published && walk.incidenceReady()) {
            published = true;
            pairs = walk.takePairs();
            diagram = CountPackingDiagram.create(structure.matrix, structure.rhs, structure.profit, target,
                    prior.point, prior.price, prior.cost, prior.rank, budget);
            if (diagram != null) {
                diagram.observe(parked[0].bits);
                services.add(Service.DIAGRAM);
            }
        }
        // Wake on a new record, not on completion of a whole sweep.
        if (rankedWalk == null && !done && (rankedWalk = walk.branch()) != null)
            services.add(Service.RANKED);
        if (pairs != null && pairs.ready()) {
            if (pairTicket == null) pairTicket = services.add(Service.PAIRS);
            else pairTicket.ready(true);
        }
        if (!done) return false;
        if (walk.supply(endpoint)) deliver(endpoint);
        if (counts == null && !joined && walk.prepareMetric()) {
            joined = true;
            return false;
        }
        exchanged = true;
        if (pairs != null && !pairs.ready()) {
            if (pairTicket != null) pairTicket.finish();
            pairs.close();
            pairs = null;
        }
        if (diagram == null && rankedWalk == null) releaseParents();
        return true;
    }

    private boolean exploreDiagram() {
        if (!diagram.advance()) return false;
        if (diagram.rejected()) {
            int cardinality = diagram.suggestedCount();
            if (section == null && cardinality > 0 && cardinality < n) {
                section = CountPackingSection.create(structure.matrix, capacity, structure.profit, target,
                        cardinality, diagram.completionPrices(), budget);
                if (section != null) services.add(Service.SECTION);
            }
            if (consensus == null) {
                consensus = CountPackingConsensus.create(structure.matrix, capacity, structure.profit, target,
                        diagram.completionPrices(), diagram.completionWidth(), walk.population(), walk.incidence(), budget);
                if (consensus != null) services.add(Service.CONSENSUS);
            }
            if (differences()) return false;
        }
        acceptDiagram(diagram.result());
        diagram.close();
        diagram = null;
        if (exchanged && rankedWalk == null) releaseParents();
        return true;
    }
    private void acceptDiagram(boolean[] assignment) {
        if (assignment != null) {
            var candidate = structure.lower.clone();
            for (int i = 0; i < n; i++)
                candidate[structure.columns[i]] = assignment[i] ? BigInteger.ONE : BigInteger.ZERO;
            budget.wordOperations(0, candidate.length + 2 * n);
            if (structure.accepts(candidate)) counts = candidate;
        }
    }

    private boolean differences() {
        int terms = words * (parked.length - 1);
        long bytes = 24L + 8L * words;
        if (terms <= 0 || !budget.tryReserveSpare(bytes)) return false;
        try {
            var changed = new long[words];
            for (int i = 1; i < parked.length; i++)
                for (int w = 0; w < words; w++) changed[w] |= parked[0].bits[w] ^ parked[i].bits[w];
            budget.wordOperations(2 * terms, 4 * terms);
            return diagram.reopen(changed, order);
        } finally {
            budget.release(bytes);
        }
    }

    final class Member {
        final long[] bits = new long[words], free = new long[m];
        final long[] amount = span == null ? null : new long[n];
        long gain;

        void change(int id, long delta) {
            if (delta == 0) return;
            if (amount == null) bits[id >>> 6] ^= 1L << id;
            else {
                if (amount[id] == 0 || amount[id] == -delta) bits[id >>> 6] ^= 1L << id;
                amount[id] += delta;
                arithmetic += m + 2;
            }
            gain += delta * value[id];
            var row = load[id];
            for (int r = 0; r < m; r++) free[r] -= delta * row[r];
            arithmetic += m + 2;
        }

        boolean add(int id) {
            if (amount == null) {
                if (!fits(id)) return false;
                change(id, 1);
                return true;
            }
            long count = span[id] - amount[id];
            for (int r = 0; r < m && count > 0; r++) {
                long weight = load[id][r];
                scans++;
                if (weight > 0) {
                    count = Math.min(count, free[r] / weight);
                    arithmetic++;
                }
            }
            change(id, count);
            return count > 0;
        }

        boolean fits(int id) {
            var row = load[id];
            for (int r = 0; r < m; r++)
                if (row[r] > free[r]) { scans += r + 1; return false; }
            scans += m;
            return true;
        }

        boolean feasible() {
            for (int r = 0; r < m; r++)
                if (free[r] < 0) { scans += r + 1; return false; }
            scans += m;
            return true;
        }

        void flip(int id) {
            change(id, (bits[id >>> 6] & (1L << id)) == 0 ? 1 : -1);
        }
    }

    static CountPackingPopulation create(CountPackingStructure s, CountPackingCore.Relaxation lp,
                                         int[] ranked, PlanningBudget b) {
        int n = s.profit.length, m = s.matrix.length;
        int bins = (int) Math.sqrt(n), words = (n + 63) >>> 6;
        if ((long) bins * words + 2L * n > Integer.MAX_VALUE) return null;
        // The view owns the exact rows. This arm copies per-unit coefficients,
        // its fractional seed and mutation ordering, never the simplex tableau.
        long bytes = 2048L + (144L + 8L * m) * n + (BREADTH + 1L) * (112L + 8L * (m + words));
        bytes += m * (64L + 8L * bins * words);
        if (s.span == null) bytes += 112L + 8L * (m + words);
        if (s.span != null) bytes += 32L * (BREADTH + 1) + 8L * n * (BREADTH + 2);
        if (!b.tryReserveSpare(bytes)) return null;
        try {
            var result = new CountPackingPopulation(s, lp, ranked, b, bytes);
            bytes = 0;
            return result;
        } finally {
            b.release(bytes);
        }
    }

    private CountPackingPopulation(CountPackingStructure s, CountPackingCore.Relaxation lp,
                                   int[] ranked, PlanningBudget b, long bytes) {
        n = s.profit.length; m = s.matrix.length; words = (n + 63) >>> 6;
        memory = bytes; budget = b; structure = s;
        services = new AnytimeQueue(b);
        services.add(Service.CROSS);
        capacity = s.rhs; target = s.target;
        random = new SplittableRandom(0x632be59bd9b4e019L + ((long) m << 32) + n);
        Integer[] byPrice = new Integer[n];
        double[] ratio = new double[n];
        // Reduced cost is (profit - price * load) / objectiveScale.
        // Sorting by minus reduced cost / profit gives the same order as
        // price * load / profit, without rescanning the tableau or matrix.
        for (int i = 0; i < n; i++) {
            byPrice[i] = i;
            ratio[i] = s.profit[i] == 0 ? Double.POSITIVE_INFINITY :
                    Math.abs(lp.cost[i]) < 1e-9 ? 0 : -lp.cost[i] / s.profit[i];
        }
        Arrays.sort(byPrice, (i, j) -> {
            scans++;
            int cmp = Double.compare(ratio[i], ratio[j]);
            if (cmp == 0) cmp = Double.compare(lp.point[i], lp.point[j]);
            return cmp != 0 ? cmp : Integer.compare(s.ranks[i], s.ranks[j]);
        });
        b.wordOperations(2 * n, scans);
        scans = 0;
        load = new long[n][m]; value = new long[n]; relaxed = new double[n];
        span = s.span == null ? null : new long[n];
        order = new int[n];
        shuffle = new int[n];
        byLoss = new int[n];
        int[] position = new int[n];
        int fractional = 0;
        for (int i = 0; i < n; i++) {
            int id = order[i] = byPrice[i];
            position[id] = shuffle[i] = i;
            long width = span == null ? 1 : (span[i] = s.span[id]);
            value[i] = s.profit[id] / width;
            relaxed[i] = lp.point[id];
            if (lp.fractional(id)) fractional++;
            for (int r = 0; r < m; r++) load[i][r] = s.matrix[r][id] / width;
        }
        coverage = CountPackingSchedule.coverage(n, fractional);
        for (int i = 0; i < n; i++) byLoss[i] = position[ranked[i]];
        b.wordOperations(n * (1 + m), n * (4 + m));

        // Cumulative buckets can only overestimate what fits. Fill inspects
        // the two tightest rows and rechecks all rows before accepting a move.
        bins = (int) Math.sqrt(n);
        pitch = new long[m];
        feasible = new long[m][bins * words];
        for (int r = 0; r < m; r++) {
            var face = feasible[r];
            long maximum = 0;
            for (var w : load) maximum = Math.max(maximum, w[r]);
            pitch[r] = maximum / bins + 1;
            for (int i = 0; i < n; i++) {
                int bucket = (int) (load[i][r] / pitch[r]);
                face[bucket * words + (i >>> 6)] |= 1L << i;
            }
            for (int x = words; x < face.length; x++) face[x] |= face[x - words];
            b.wordOperations(2 * n + face.length, n);
        }
        pool = new Member[BREADTH];
        for (int i = 0; i < pool.length; i++) pool[i] = new Member();
        child = new Member();
        endpoint = span == null ? new Member() : null;
        // Retain a detached hint. This does not keep the closed simplex tableau alive.
        long extra = CountPackingVolume.Prior.bytes(n, m);
        if (span == null && b.tryReserveSpare(extra)) {
            try {
                b.wordOperations(2 * n + 2 * m, 2 * n);
                prior = new CountPackingVolume.Prior(lp, ranked);
                this.memory += extra;
                extra = 0;
            } finally { b.release(extra); }
        }
    }

    /** Work is charged in bounded chunks. The offspring and crossover mask
     * survive a yield, including a handoff to a different worker. */
    private enum Phase { START, ROUND, SHUFFLE, CROSS, REPAIR, FILL, COMPARE }
    private Phase phase = Phase.START;
    private int index, face, second, lo, hi, slot;
    private long mask;
    private int mutations;
    private Member mate;
    private double noise;

    private Member select() {
        var a = pool[random.nextInt(size)];
        var b = pool[random.nextInt(size)];
        arithmetic += 3;
        return a.gain >= b.gain ? a : b;
    }

    private void start() {
        if (iterations - Math.max(improvedAt, restart) > EPOCH) {
            size = 0;
            restart = iterations;
            nextEpoch = restart + EPOCH;
        }
        index = 0;
        mask = 0;
        if (size < pool.length && iterations - restart < 2L * pool.length) {
            Arrays.fill(child.bits, 0L);
            if (span != null) Arrays.fill(child.amount, 0L);
            System.arraycopy(capacity, 0, child.free, 0, m);
            child.gain = 0;
            // Round around the LP basis, retaining unrelated greedy
            // parents so a coordinate fixed at the LP vertex can change.
            if (size < pool.length * 3 / 4 && iterations - restart < pool.length * 3 / 2) {
                noise = (double) size / pool.length * Math.min(1.0, (double) (3 * m + 4) / n);
                phase = Phase.ROUND;
            } else {
                index = n;
                phase = Phase.SHUFFLE;
            }
        } else {
            var parent = select();
            mate = select();
            mutations = 0;
            System.arraycopy(parent.free, 0, child.free, 0, m);
            System.arraycopy(parent.bits, 0, child.bits, 0, words);
            if (span != null) System.arraycopy(parent.amount, 0, child.amount, 0, n);
            child.gain = parent.gain;
            phase = Phase.CROSS;
        }
        scans += words + m + (span == null ? 0 : n);
    }

    private void round(int id) {
        double p = relaxed[id];
        if (span == null) {
            if (random.nextDouble() < p * (1 - noise) + noise * 0.5) child.change(id, 1);
        } else {
            long quantity = (long) (p * span[id] + random.nextDouble());
            if (random.nextDouble() < noise) quantity = random.nextLong(span[id] + 1);
            child.change(id, Math.max(0, Math.min(span[id], quantity)));
            arithmetic += 4;
        }
        arithmetic += 3;
    }

    private void cross() {
        if (mask == 0) {
            if (index == words) {
                // Most mutations are near the LP boundary, the others
                // can reach any column, even one absent in both parents.
                // A geometric radius crosses barriers that are invisible
                // to a one-gene mutation. Keep at most four moves.
                if (mutations == 0) {
                    mutations = 1 + Long.numberOfTrailingZeros(random.nextLong() | 8L);
                    arithmetic++;
                }
                int id = random.nextInt(4) == 0 ? random.nextInt(n) : byLoss[random.nextInt(Math.min(n, 3 * m))];
                arithmetic += 4;
                if (span == null) child.flip(id);
                else child.change(id, random.nextLong(span[id] + 1) - child.amount[id]);
                if (--mutations == 0) beginRepair();
                return;
            }
            long x = child.bits[index], y = mate.bits[index++];
            mask = random.nextLong() & (span == null ? x ^ y : x | y);
            arithmetic += 3;
            if (mask == 0) return;
        }
        int id = ((index - 1) << 6) + Long.numberOfTrailingZeros(mask);
        if (span == null) child.flip(id);
        else child.change(id, mate.amount[id] - child.amount[id]);
        mask &= mask - 1;
        arithmetic++;
    }

    private void beginRepair() {
        phase = Phase.REPAIR;
        index = words;
        mask = 0;
    }

    private void repair() {
        // Drop least profitable per priced unit first. In an integer box
        // remove only the copies needed to cover the binding shortfall.
        while (mask == 0 && index > 0) {
            mask = child.bits[--index];
            scans++;
        }
        if (mask == 0 || child.feasible()) {
            beginFill();
            return;
        }
        int id = (index << 6) + 63 - Long.numberOfLeadingZeros(mask);
        mask ^= 1L << id;
        if (span == null) child.change(id, -1);
        else {
            long remove = 0;
            for (int r = 0; r < m; r++) {
                long weight = load[id][r];
                if (weight > 0 && child.free[r] < 0) {
                    remove = Math.max(remove, 1 + (-child.free[r] - 1) / weight);
                    arithmetic += 3;
                }
            }
            scans += m;
            child.change(id, -Math.min(child.amount[id], remove));
        }
        arithmetic++;
    }

    private void tighten() {
        face = second = -1;
        lo = hi = bins;
        for (int r = 0; r < m; r++) {
            long slice = child.free[r] / pitch[r];
            if (slice < lo) {
                second = face; hi = lo;
                face = r; lo = (int) slice;
            } else if (slice < hi) {
                second = r; hi = (int) slice;
            }
        }
        arithmetic += m;
        scans += m;
    }

    private void beginFill() {
        tighten();
        phase = Phase.FILL;
        index = 0;
        mask = 0;
    }

    private void filter(int word) {
        if (face >= 0) mask &= feasible[face][lo * words + word];
        if (second >= 0) mask &= feasible[second][hi * words + word];
        arithmetic += 2;
    }

    private void fill() {
        while (mask == 0 && index < words) {
            mask = span == null ? ~child.bits[index] : -1L;
            filter(index++);
            scans++;
        }
        int id = ((index - 1) << 6) + Long.numberOfTrailingZeros(mask);
        if (mask == 0 || id >= n || value[id] == 0) {
            score();
            return;
        }
        boolean added = child.add(id);
        mask &= mask - 1;
        arithmetic++;
        // Adding a column can only reduce slack. Intersect the unvisited
        // bits with the new bottlenecks, never restart the scan. Each
        // excluded column fails at least one capacity for a single unit.
        if (added && (mask != 0 || index < words)) {
            tighten();
            if (mask != 0) filter(index - 1);
        }
    }

    private void score() {
        if (child.gain > best) {
            best = child.gain;
            improvedAt = iterations + 1;
            if (iterations >= BREADTH) improvements++;
        }
        // A candidate at the target goes directly to exact checking.
        // Population maintenance is optional once we have a witness.
        if (child.gain >= target) return;
        slot = 0;
        int high = size;
        while (slot < high) {
            int mid = (slot + high) >>> 1;
            if (pool[mid].gain > child.gain) slot = mid + 1;
            else high = mid;
            scans++;
        }
        index = slot;
        phase = slot == pool.length ? Phase.START : Phase.COMPARE;
    }

    private void compare() {
        if (index < size && pool[index].gain == child.gain) {
            var other = pool[index++];
            int diff = span == null ? Arrays.mismatch(other.bits, child.bits) : Arrays.mismatch(other.amount, child.amount);
            scans += diff < 0 ? (span == null ? words : n) : diff + 1;
            if (diff < 0) phase = Phase.START;
            return;
        }
        int last = Math.min(size, pool.length - 1);
        var displaced = pool[last];
        if (last > slot) System.arraycopy(pool, slot, pool, slot + 1, last - slot);
        pool[slot] = child;
        child = displaced;
        size = last + 1;
        scans += last - slot + 1;
        phase = Phase.START;
    }

    private void advance() {
        switch (phase) {
            case START -> start();
            case ROUND -> {
                round(index++);
                if (index == n) beginRepair();
            }
            case SHUFFLE -> {
                int at = random.nextInt(index), id = shuffle[at];
                shuffle[at] = shuffle[--index];
                shuffle[index] = id;
                if (value[id] > 0) child.add(id);
                arithmetic += 2;
                if (index == 0) score();
            }
            case CROSS -> cross();
            case REPAIR -> repair();
            case FILL -> fill();
            case COMPARE -> compare();
        }
    }

    private boolean evolve() {
        arithmetic = scans = 0;
        // A chromosome may span visits. Pay for completed operations only.
        int left = Long.SIZE;
        do {
            advance();
        } while (best < target && phase != Phase.START && --left > 0);
        budget.wordOperations(arithmetic, scans);
        if (best >= target) {
            deliver(child);
            return true;
        }
        if (phase == Phase.START) {
            iterations++;
            if (prior != null) {
                boolean rotateNow = iterations == nextEpoch;
                if (rotateNow) nextEpoch += EPOCH;
                if (!launched) {
                    long stalled = iterations - Math.max(improvedAt, restart);
                    if (rotateNow || size > 1 && stalled >= (long) size * n) launch();
                } else if (rotateNow) {
                    if (volume == null) startSample();
                    else rotate = true;
                }
            }
        }
        return false;
    }

    private boolean advance(Service service) {
        switch (service) {
            case CROSS: return evolve();
            case ORDERED:
                if (!ordered.advance()) return false;
                counts = ordered.result();
                ordered.close();
                ordered = null;
                return true;
            case SAMPLE: return sample();
            case WALK: return exchange();
            case RANKED:
                if (!rankedWalk.advance()) return false;
                if (rankedWalk.supply(endpoint)) deliver(endpoint);
                rankedWalk.close();
                rankedWalk = null;
                if (exchanged && diagram == null) releaseParents();
                return true;
            case DIAGRAM: return exploreDiagram();
            case PAIRS:
                if (!pairs.step()) {
                    if (!pairs.ready()) {
                        if (exchanged) {
                            pairs.close();
                            pairs = null;
                            return true;
                        }
                        pairTicket.ready(false);
                    }
                    return false;
                }
                long gain = pairs.supply(endpoint.bits, endpoint.free);
                pairs.close();
                pairs = null;
                if (gain >= 0) deliver(endpoint);
                return true;
            case SECTION:
                if (!section.advance()) return false;
                acceptDiagram(section.result());
                section.close();
                section = null;
                return true;
            case CONSENSUS:
                if (!consensus.advance()) return false;
                acceptDiagram(consensus.result());
                consensus.close();
                consensus = null;
                return true;
            default: throw new IllegalStateException();
        }
    }

    // In a single word the exact lane can already cover the full box.
    // Keep normal priority for repairs while that proof is within reach.
    void prioritize(AnytimeQueue.Turn turn) {
        if (!launched && n > Long.SIZE) turn.focus(coverage);
    }

    @Override public boolean step() {
        if (counts != null) return true;
        budget.checkpoint();
        long start = budget.threadTicks();
        try {
            if (!launched) return evolve();
            var ticket = services.select();
            if (ticket == null) return true;
            try (var turn = ticket.begin()) {
                var service = (Service) ticket.key();
                if (n > Long.SIZE) turn.focus(switch (service) {
                    // The stochastic searches alternate between population
                    // and column orderings. Use their mean width, capped by
                    // the LP face. Ranked starts cover parents and local edits.
                    case SAMPLE, CROSS -> Math.min(coverage, (n + (long) size) / 2);
                    case RANKED -> rankedWalk.rankedChoices();
                    default -> coverage;
                });
                long before = improvements;
                do {
                    if (advance(service)) {
                        ticket.finish();
                        break;
                    }
                } while (!turn.yielded());
                if (improvements != before) turn.progress();
            }
            return counts != null;
        } finally {
            work += charges.add(budget, start);
        }
    }

    private void deliver(Member proposal) {
        var x = point(proposal);
        // This row space and the caller's restored model are checked
        // independently of all approximate rankings and cached deltas.
        if (structure.accepts(x)) counts = x;
    }

    @Override public long work() { return work; }
    @Override public long progress() { return improvements; }
    @Override public BigInteger[] counts() { return counts; }
    @Override public boolean matches(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high) {
        return structure.rows.equals(rows) && Arrays.equals(low, structure.lower) && Arrays.equals(high, structure.upper);
    }

    @Override public void close() {
        if (section != null) { section.close(); section = null; }
        if (diagram != null) { diagram.close(); diagram = null; }
        if (consensus != null) { consensus.close(); consensus = null; }
        if (ordered != null) { ordered.close(); ordered = null; }
        if (volume != null) { volume.close(); volume = null; }
        if (pairs != null) { pairs.close(); pairs = null; }
        releaseParents();
        prior = null;
        budget.release(memory); memory = 0;
    }

    boolean canOfferParent() {
        return memory != 0 && launched && size != 0 &&
                pool[0].gain == best && best < target;
    }

    int parentCount() { return size; }
    BigInteger[] parentPoint(int rank) { return point(pool[rank]); }

    private BigInteger[] point(Member point) {
        var x = structure.lower.clone();
        for (int i = 0; i < n; i++) {
            budget.check();
            int column = structure.columns[order[i]];
            if (span == null) x[column] = (point.bits[i >>> 6] & (1L << i)) == 0 ? BigInteger.ZERO : BigInteger.ONE;
            else {
                var amount = BigInteger.valueOf(point.amount[i]);
                x[column] = structure.reversed != null && structure.reversed[order[i]] ?
                        structure.upper[column].subtract(amount) : x[column].add(amount);
            }
        }
        return x;
    }
}
