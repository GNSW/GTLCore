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
    private static final int BREADTH = 100;
    static final long EPOCH = (long) BREADTH * BREADTH;

    private final CountPackingStructure structure;
    private final PlanningBudget.Charges charges = new PlanningBudget.Charges();
    private long until, work, improvements;
    private boolean paused;
    private BigInteger[] counts;
    private final PlanningBudget budget;
    private long memory;
    private final SplittableRandom random;
    private final int n, m, words;
    private final int[] order, shuffle;
    private final long[][] load;
    private final long[] value, capacity, span;
    private final long target;
    private final int bins;
    private final long[] pitch;
    private final long[][] feasible;
    private final Member[] pool;
    private Member child;
    private long restart;
    private int size, arithmetic, scans;
    private long best, iterations, improvedAt;
    private final double[] relaxed;
    private CountPackingVolume.Prior prior;
    private CountPackingVolume volume;
    private long nextEpoch = EPOCH, epochStart, volumeUntil, trials;
    private final int[] byLoss;

    // Keep a detached set of promising parents. It may be visited while
    // the ordinary crossover, or its conditional sampler, is suspended.
    private Member[] parked;
    private long parkedBytes, generationWork, walkCredit;
    private CountPackingSection section;
    private long firstCredit, sectionEnd;
    private int cardinality;
    private double[] priceHint;
    private CountPackingWalk walk;
    private CountPackingPairs pairs;
    private boolean attempted, joined;
    private long tail, exchangeLead;
    private boolean diagramVisited;
    private long verification;
    private CountPackingDiagram diagram, relay;
    private CountPackingConsensus consensus;

    // Preserve the correlations which a population restart discards.
    private void saveParents() {
        long bytes = 64L + size * (112L + 8L * (m + words));
        int scans = size * (m + words + 2);
        if (budget.remainingWork() <= scans || !budget.tryReserveSpare(bytes)) return;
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

    private void finishWalk() {
        if (walk != null) {
            walk.close();
            walk = null;
        }
        walkCredit = 0;
        parked = null;
        budget.release(parkedBytes);
        memory -= parkedBytes;
        parkedBytes = 0;
    }

    // Fix both ceilings at admission. The follow-up may reuse the unspent
    // prefix, never the work it has already consumed. Neither a yield nor
    // resuming an earlier sampling trial can refill the total.
    boolean offerWalk(long firstPass, long grant) {
        if (!attempted && firstPass > 0 && grant > 0 && iterations >= EPOCH && size > 1 && prior != null) {
            long available = Math.min(generationWork, Math.min(grant, budget.remainingWork()));
            int parents = parked == null ? size : parked.length;
            if (Math.min(available, firstPass) < CountPackingWalk.setupWork(n, parents, m)) return false;
            attempted = true;
            walkCredit = available;
            firstCredit = Math.min(firstPass, available);
            tail = available - firstCredit;
        }
        if (walkCredit > 0) return true;
        // A rejected price model can propose one new frontier. Its single
        // window cannot exceed either the original or the current first pass.
        // The walk itself cannot restart, even if the relay is still active.
        if (sectionEnd == 0 && priceHint != null && firstPass > 0 && grant > 0) {
            long trial = Math.min(firstCredit, Math.min(firstPass, grant));
            if (Math.min(trial, budget.remainingWork()) <= verification + CountPackingSection.setup(n, m)) return false;
            sectionEnd = CountContinuation.deadline(work, trial, budget);
            exchangeLead = 0;
        }
        return work < sectionEnd;
    }

    // The relay owns the fitted prices while it is live. Move their
    // existing charge only if the next pass still needs them at retirement.
    private void retireRelay() {
        if (priceHint != null) memory += relay.closeKeepingPrices();
        else relay.close();
        relay = null;
    }

    // Spend from a fixed window, including competing relay service.
    // Consume the proposal once, even when workspace is no longer available.
    private boolean exploreSection() {
        long room = Math.min(sectionEnd - work, budget.remainingWork()) - verification;
        if (section == null) {
            section = CountPackingSection.create(structure.matrix, capacity, structure.profit, target,
                    cardinality, priceHint, budget, room);
            if (relay == null) {
                long bytes = CountPackingDiagram.priceBytes(priceHint);
                budget.release(bytes);
                memory -= bytes;
            }
            priceHint = null;
        }
        if (section != null && !section.advance(room)) return false;
        sectionEnd = 0;
        if (section == null) return false;
        try { return acceptDiagram(section.result()); }
        finally { section.close(); section = null; }
    }

    private boolean exploreDiagram() {
        if (diagram == null) {
            diagramVisited = true;
            // Reserve the mandatory lift and check before the first decision.
            // An original term has at most 45 coefficient bits, with at most
            // 31 additional carry bits in a sum, including fixed coordinates.
            int dim = structure.lower.length;
            if (walkCredit < dim || budget.remainingWork() < dim) return false;
            int bits = 1;
            for (var high : structure.upper) bits = Math.max(bits, high.bitLength());
            budget.wordOperations(0, dim);
            long limbs = (bits + 45L + 31 + 63) / 64;
            if (structure.entries > walkCredit / limbs) return false;
            verification = (structure.entries * limbs + 1) / 2 + 2L * dim;
            diagram = CountPackingDiagram.create(structure.matrix, structure.rhs, structure.profit, target,
                    prior.point, prior.price, prior.cost, prior.rank, budget, walkCredit - dim - verification);
            if (diagram != null && (parked != null || size > 0))
                diagram.observe((parked == null ? pool[0] : parked[0]).bits);
            return false;
        }
        if (!diagram.advance(walkCredit - verification)) return false;
        if (diagram.rejected()) {
            relay = diagram;
            diagram = null;
            cardinality = relay.suggestedCount();
            if (cardinality > 0 && cardinality < n) priceHint = relay.completionPrices();
            // The rejected diagram still owns its prices. Use only the frozen
            // walk grant, while the live or parked parents cannot change.
            consensus = CountPackingConsensus.create(structure.matrix, capacity, structure.profit, target,
                    relay.completionPrices(), relay.completionWidth(), walk.population(), walk.incidence(),
                    budget, walkCredit - verification);
            return false;
        }
        boolean delivered = acceptDiagram(diagram);
        diagram.close();
        diagram = null;
        return delivered;
    }

    private boolean acceptDiagram(CountPackingDiagram diagram) {
        return acceptDiagram(diagram.result());
    }

    private boolean acceptDiagram(boolean[] assignment) {
        if (assignment != null) {
            var candidate = structure.lower.clone();
            for (int i = 0; i < n; i++)
                candidate[structure.columns[i]] = assignment[i] ? BigInteger.ONE : BigInteger.ZERO;
            budget.wordOperations(0, candidate.length + 2 * n);
            if (structure.accepts(candidate)) counts = candidate;
        }
        return counts != null;
    }

    private boolean differences(long room) {
        var parents = parked == null ? pool : parked;
        int length = parked == null ? size : parked.length;
        int terms = words * (length - 1);
        long bytes = 24L + 8L * words;
        if (terms <= 0 || room < 2L * terms || !budget.tryReserveSpare(bytes)) return false;
        try {
            var changed = new long[words];
            for (int i = 1; i < length; i++)
                for (int w = 0; w < words; w++) changed[w] |= parents[0].bits[w] ^ parents[i].bits[w];
            budget.wordOperations(2 * terms, 4 * terms);
            return relay.reopen(changed, order, room - 2L * terms);
        } finally {
            budget.release(bytes);
        }
    }

    private boolean transfer() {
        long room = budget.remainingWork();
        boolean borrowed = !relay.preparing() && volume != null && volumeUntil - generationWork < room;
        if (relay.preparing()) room = Math.min(room, walkCredit);
        else if (borrowed) room = volumeUntil - generationWork;
        room -= verification;
        if (consensus != null) {
            if (!consensus.advance(room)) return false;
            boolean accepted = acceptDiagram(consensus.result());
            consensus.close();
            consensus = null;
            if (accepted) retireRelay();
            return accepted;
        }
        if (relay.rejected() ? differences(room) : !relay.advance(room, borrowed)) return false;
        boolean result = acceptDiagram(relay);
        retireRelay();
        return result;
    }

    private boolean exchange() {
        if (walk == null) {
            var source = parked == null ? pool : parked;
            walk = CountPackingWalk.create(source, parked == null ? size : parked.length,
                    load, value, target, order, byLoss, prior, budget, walkCredit - tail);
            if (walk == null) finishWalk();
            return false;
        }
        if (!walk.advance(walkCredit - tail)) return false;
        boolean valid = walk.supply(child);
        if (!valid && !joined) {
            if (walk.prepareMetric()) {
                pairs = walk.takePairs();
                tail = 0;
                joined = true;
                return false;
            }
        }
        finishWalk();
        if (!valid) return false;
        score();
        return deliver();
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
        // The view owns the exact rows. This arm copies per-unit coefficients,
        // its fractional seed and mutation ordering, never the simplex tableau.
        long bytes = 2048L + (144L + 8L * m) * n + (BREADTH + 1L) * (112L + 8L * (m + words));
        bytes += m * (64L + 8L * bins * words);
        if (s.span != null) bytes += 32L * (BREADTH + 1) + 8L * n * (BREADTH + 2);
        // Leave room for setup and at least one chromosome. All actual
        // work is still charged to the shared account.
        if (b.remainingWork() < (long) (4 * m + 12) * n || !b.tryReserve(bytes)) return null;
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
        for (int i = 0; i < n; i++) {
            int id = order[i] = byPrice[i];
            position[id] = shuffle[i] = i;
            long width = span == null ? 1 : (span[i] = s.span[id]);
            value[i] = s.profit[id] / width;
            relaxed[i] = lp.point[id];
            for (int r = 0; r < m; r++) load[i][r] = s.matrix[r][id] / width;
        }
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
        // Retain a detached hint. This does not keep the closed simplex tableau alive.
        long extra = CountPackingVolume.Prior.bytes(n, m);
        if (span == null && b.remainingWork() > 2L * n + m && b.tryReserveSpare(extra)) {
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
            // A restarted population has no parents. Let it earn its
            // own uninterrupted epoch before funding another proposal.
            nextEpoch = restart + EPOCH;
            epochStart = generationWork;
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

    @Override public boolean step() {
        if (counts != null || paused) return true;
        budget.checkpoint();
        if (work >= until) return paused = true;
        long start = budget.threadTicks();
        // A previous sampling trial may have been interrupted mid-draw.
        // After joining the saved parents, interleave its remaining work
        // with the metric using paid service, independent of worker slices.
        // Join the first walk and the paired search before trying a new
        // restriction. All three and the final metric share one frozen grant.
        // Capture dissent while the saved parents still belong to this
        // diagram. Its integer ledger stays part of the same bounded visit.
        boolean deciding = joined && walk != null && pairs == null && walkCredit > 0 &&
                (!diagramVisited || diagram != null || relay != null && relay.preparing());
        boolean competing = !deciding && joined && walk != null && pairs == null && walkCredit > 0;
        // Interleave a live transfer even when sampling has drained. Its
        // generation turn did not own any of the metric's remaining grant.
        boolean shared = competing && volume != null;
        boolean alternate = shared || competing && relay != null;
        // A ready transfer must not wait for a speculative refit. Reuse the
        // same paid-service alternation during setup. Once a layer is ready,
        // finish this finite pass or return the remainder to the portfolio.
        boolean preparing = sectionEnd > work && section != null && section.preparing()
                && relay != null && !relay.parked();
        boolean serving = sectionEnd > 0 && (!preparing || exchangeLead <= 0);
        boolean proposed = deciding || serving;
        try {
            if (serving) return exploreSection();
            if (deciding) return relay != null ? transfer() : exploreDiagram();
            if (pairs != null) {
                proposed = true;
                if (!pairs.step(walkCredit)) return false;
                long gain = pairs.supply(child.bits, child.free);
                pairs.close();
                pairs = null;
                if (gain < 0) return false;
                child.gain = gain;
                score();
                return deliver();
            }
            // Only read the live pool between completed offspring.
            boolean ready = walk != null || walkCredit > 0 && (parked != null || phase == Phase.START);
            if (ready && (!alternate || exchangeLead <= 0)) {
                proposed = true;
                return exchange();
            }
            // The metric keeps its existing turns. The optional transfer
            // consumes a population turn, sharing any active sampling grant.
            if (relay != null && (volume == null || !relay.parked())) return transfer();
            if (volume != null) {
                if (!volume.advance(volumeUntil - generationWork)) return false;
                counts = volume.result();
                volume.close(); volume = null;
                epochStart = generationWork;
                return counts != null;
            }
            if (prior != null && phase == Phase.START && iterations == nextEpoch) {
                if (trials == 0 && size == pool.length && !attempted) saveParents();
                long credit = Math.min(generationWork - epochStart, budget.remainingWork());
                nextEpoch += EPOCH;
                epochStart = generationWork;
                volume = CountPackingVolume.create(structure, prior, budget, credit, trials++);
                if (volume != null) {
                    volumeUntil = CountContinuation.deadline(generationWork, credit, budget);
                    return false;
                }
            }
            // Keep room for the final indivisible move (copy, repair of one
            // column, or insertion), measured in quarter units. A short
            // request tail stays available to the other owners.
            long available = Math.min(CountPortfolioPolicy.MIN_QUANTUM, budget.remainingWork()) * 4;
            int burst = Math.max(pool.length + 16, Math.max(n + m + words + 16, 12 * m + words + 32));
            if (available < burst) return true;
            long batch = Math.min(available - burst, 4 * Math.min(until - work, CountPortfolioPolicy.MIN_QUANTUM));
            scans = arithmetic = 0;
            do {
                advance();
            } while (best < target && phase != Phase.START && 2 * arithmetic + scans < batch);
            budget.wordOperations(arithmetic, scans);
            // A trial includes duplicate detection and replacement. Count
            // it only once those operations have finished across yields.
            if (phase == Phase.START || best >= target) iterations++;
            if (best < target) return false;
            return deliver();
        } finally {
            long paid = charges.add(budget, start);
            work += paid;
            // The request and the outer portfolio see every operation once.
            // An interrupted subproblem spends none of the other's credit.
            if (alternate || preparing) exchangeLead += proposed ? paid : -paid;
            if (proposed || shared) walkCredit = Math.max(0, walkCredit - paid);
            if (walkCredit == 0 && diagram != null) { diagram.close(); diagram = null; }
            if (!proposed) generationWork += paid;
        }
    }

    private boolean deliver() {
        var x = point(child);
        // This row space and the caller's restored model are checked
        // independently of all approximate rankings and cached deltas.
        if (structure.accepts(x)) counts = x;
        return true;
    }

    @Override public void resume(long quantum) { until = CountContinuation.deadline(work, quantum, budget); paused = false; }
    @Override public long work() { return work; }
    boolean seeded() { return best > 0; }
    @Override public long progress() { return improvements; }
    @Override public BigInteger[] counts() { return counts; }
    @Override public boolean paused() { return paused; }
    @Override public boolean matches(List<ExactLinearProgram.Constraint> rows, BigInteger[] low, BigInteger[] high) {
        return structure.rows.equals(rows) && Arrays.equals(low, structure.lower) && Arrays.equals(high, structure.upper);
    }

    @Override public void close() {
        if (section != null) { section.close(); section = null; }
        if (diagram != null) { diagram.close(); diagram = null; }
        if (consensus != null) { consensus.close(); consensus = null; }
        if (relay != null) { relay.close(); relay = null; }
        if (volume != null) { volume.close(); volume = null; }
        if (pairs != null) { pairs.close(); pairs = null; }
        finishWalk();
        priceHint = null;
        sectionEnd = 0;
        prior = null;
        budget.release(memory); memory = 0;
    }

    boolean canOfferParent() {
        return memory != 0 && span == null && iterations >= EPOCH && size != 0 &&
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
