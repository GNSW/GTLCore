// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * A positive-only ordering of a fixed firing vector between two exact
 * markings. A prefix spends its inputs, a suffix (grown in reverse) spends
 * its outputs. They share the outstanding counts, never their inventories.
 * Any unplaced firing, wide accumulator or dead end discards this proposal.
 */
final class CountPeriodWindow<K> implements AutoCloseable {
    private final CountScheduleInput<K> model;
    private final BigInteger[] counts;
    private final BigInteger repetitions;
    private final int length, maxSpan;
    private final PlanningBudget budget;
    private final int[] total, left;
    private final Port[][] ports;
    private final Map<K, Place> places = new LinkedHashMap<>();
    private final Side front, back;
    private int cursor, unfinished, span = 1;
    private long memory, programBytes;
    private Iterator<Map.Entry<K, Place>> opening;
    private boolean scanning, shared, batchSensitive, blockedEndpoint;
    // Each restart restores the primitive counts and both inventories.
    // Only the selection of contested firings differs between passes.
    private enum Order { LATE, EARLY, BALANCED, PREFIX, ACCESS, SUFFIX }
    // Delay transitions with late startup in a forward relaxation by
    // placing them in the suffix. Reverse both directions on the retry.
    private Order order = Order.LATE;
    private Layers layers;
    private int relaxedOpenings;
    private boolean chosePrefix, choseSuffix, contestedOpening;
    private boolean stalled, nearEnd, favorPrefix;
    private PlanStep bulk, result;
    private Expansion expansion;
    private Journal journal;
    private OpeningClosure reach;
    private Access access;

    private static final class Place {
        long in, out, first, last;
        long baseIn, baseOut, low, head, tail;
        long offered, threshold, spare = Long.MAX_VALUE;
        int epoch;
        int consumers, suppliers, users, producers, transfers;
        Watch forward, reverse;
        ReturnStock hold;
    }

    /**
     * Each step pays its gross input before receiving a return. Track
     * the cheapest non-depleting operation from each end, and the largest
     * returned batch. The possible peak is current stock plus all remaining
     * positive net gains. A step reduces it only by its net loss.
     */
    private static final class ReturnStock {
        long forward, reverse, refund, peak, gross;
        int increase, decrease, largest;

        ReturnStock(Place p) {
            forward = p.suppliers > 0 ? 0 : Long.MAX_VALUE;
            reverse = p.consumers > 0 ? 0 : Long.MAX_VALUE;
        }

        boolean atRisk(boolean fromEnd, int i, long low, long gain) {
            long seed = fromEnd ? reverse : forward;
            return gross > low && largest != i || seed > gain && seed != Long.MAX_VALUE;
        }

        void add(int i, long in, long out, int n) {
            if (out >= in && in < forward) { forward = in; increase = i; }
            if (in >= out && out < reverse) { reverse = out; decrease = i; }
            if (in == 0 || out == 0) return;
            refund += n * Math.min(in, out);
            if (Math.max(in, out) > gross) {
                gross = Math.max(in, out);
                largest = i;
            }
        }
    }

    // An entire list is unchanged unless the stock crosses its range
    // or the last competing withdrawal disappears (or reappears on undo).
    private record Watch(int index, long need, Watch next, long minimum, long maximum, int size) {
        Watch(int index, long need, Watch next) {
            this(index, need, next, next == null ? need : Math.min(need, next.minimum),
                    next == null ? need : Math.max(need, next.maximum), next == null ? 1 : next.size + 1);
        }
    }

    private record Port(Place place, long in, long out) {
        // index() and open() bound limit * debit from both ends.
        int payable(boolean reverse, long available, int limit) {
            long debit = reverse ? out : in;
            if (available < debit) return 0;
            long loss = debit - (reverse ? in : out);
            return loss > 0 && (limit - 1L) * loss > available - debit
                    ? 1 + (int) ((available - debit) / loss) : limit;
        }

        long nextDebit(boolean reverse, int paid) {
            return reverse ? out + paid * (out - in) : in + paid * (in - out);
        }
    }

    private static final class Side {
        final boolean reverse;
        // Re-evaluate a recipe only on crossing an input threshold or
        // losing its last competitor. Contested but enabled recipes stay
        // eligible between events. Their relative priority depends on left[].
        final BitSet dirty, ready;
        final int[] conflicts, degree, placed;
        final boolean[] sensitive;
        final Place[] waiting;
        int postpone = -1;
        final ArrayList<PlanStep> steps = new ArrayList<>();

        Side(int n, boolean reverse) {
            this.reverse = reverse;
            dirty = new BitSet(n);
            ready = new BitSet(n);
            conflicts = new int[n];
            degree = new int[n];
            placed = new int[n];
            sensitive = new boolean[n];
            waiting = new Place[n];
        }

        void changed(Place place, Watch first, long before, long after, boolean resolved, int[] left, PlanningBudget budget) {
            if (first == null || !resolved && (before == after ||
                    Math.min(before, after) >= first.maximum || Math.max(before, after) < first.minimum)) return;
            // A blocked recipe only needs its first unpaid input to
            // wake it. A partial batch clears that hint because a different
            // port can limit the next firing. Undo dirties both ends.
            budget.charge(first.size);
            for (var w = first; w != null; w = w.next) {
                if (left[w.index] == 0) continue;
                // A blocked action cannot become ready by losing
                // stock or a competitor. It needs an upward crossing.
                // Initial scans and journal restores dirty it explicitly.
                if (ready.get(w.index) ? resolved || after < w.need
                        : (waiting[w.index] == null || waiting[w.index] == place) && before < w.need && after >= w.need)
                    dirty.set(w.index);
            }
        }
    }

    static <K> CountPeriodWindow<K> create(CountScheduleInput<K> model, BigInteger[] counts,
                                           long incidences, BigInteger minimumRepeat, PlanningBudget budget) {
        BigInteger divisor = BigInteger.ZERO, sum = BigInteger.ZERO;
        // Integer arrays must address a whole lifted word. Let actual memory
        // and array indices bound it, including the extra terminal prefix.
        long base = 1576L + 160L * counts.length + 352L * incidences;
        if (base >= budget.memoryLimitBytes()) return null;
        int maxLength = (int) Math.min(Integer.MAX_VALUE - 8L, (budget.memoryLimitBytes() - base) / 128L);
        BigInteger limit = BigInteger.valueOf(maxLength);
        for (var count : counts) if (count.signum() > 0) {
            budget.check();
            // A gcd can only decrease by divisibility. Once it is one
            // neither a common repeat nor a shorter word can appear.
            if (!divisor.equals(BigInteger.ONE)) divisor = divisor.gcd(count);
            sum = sum.add(count);
            if (divisor.equals(BigInteger.ONE) &&
                    (minimumRepeat.compareTo(BigInteger.ONE) > 0 || sum.compareTo(limit) > 0)) return null;
        }
        if (divisor.signum() == 0 || divisor.compareTo(minimumRepeat) < 0) return null;
        var period = sum.divide(divisor);
        if (period.compareTo(limit) > 0) return null;
        long bytes = base + 128L * period.intValue();
        if (!budget.tryReserve(bytes)) return null;
        try {
            return new CountPeriodWindow<>(model, counts, divisor, period.intValueExact(), maxLength, budget, bytes);
        } catch (RuntimeException | Error failure) {
            budget.release(bytes);
            throw failure;
        }
    }

    private CountPeriodWindow(CountScheduleInput<K> model, BigInteger[] counts,
                              BigInteger repetitions, int length, int limit, PlanningBudget budget, long memory) {
        this.model = model;
        this.counts = counts;
        this.repetitions = repetitions;
        this.length = length;
        maxSpan = repetitions.min(BigInteger.valueOf(limit / length)).intValueExact();
        this.budget = budget;
        this.memory = memory;
        programBytes = 512L + 128L * length;
        total = new int[counts.length];
        left = new int[counts.length];
        ports = new Port[counts.length][];
        front = new Side(counts.length, false);
        back = new Side(counts.length, true);
    }

    boolean step() {
        if (access != null && access.proposal >= 0) {
            access.advance();
            return false;
        }
        if (journal != null && journal.undoing) return journal.undo();
        if (expansion != null) return expansion.step();
        if (cursor < counts.length) {
            int i = cursor++;
            if (order == Order.LATE) {
                if (counts[i].signum() > 0 && !index(i)) return true;
            } else if (total[i] > 0) {
                unfinished++;
                left[i] = total[i] * span;
            }
            return false;
        }
        if (!shared) return true;
        if (!scanning) {
            if (opening == null) opening = places.entrySet().iterator();
            if (opening.hasNext()) return !open(opening.next());
            scanning = true;
        }
        if (unfinished == 0) {
            budget.charge(back.steps.size() + front.steps.size());
            for (int i = back.steps.size() - 1; i >= 0; i--) front.steps.add(back.steps.get(i));
            var body = new PlanStep.Sequence(front.steps);
            if (bulk != null) result = new PlanStep.Sequence(List.of(bulk, body));
            else if (span == 1) result = PlanStep.repeat(body, repetitions);
            else {
                var qr = repetitions.divideAndRemainder(BigInteger.valueOf(span));
                if (qr[1].signum() == 0) result = PlanStep.repeat(body, qr[0]);
                else {
                    // N = (q-1)k + (k+r). An isolated r may be too small
                    // to start. Admit one longer final block instead.
                    if (qr[0].compareTo(BigInteger.ONE) > 0) bulk = PlanStep.repeat(body, qr[0].subtract(BigInteger.ONE));
                    int rest = qr[1].intValueExact();
                    return rest > maxSpan - span || restart(span + rest);
                }
            }
            return true;
        }
        if (consider(front)) return false;
        if (front.ready.isEmpty()) return blocked();
        if (access != null) return access.pick();
        if (consider(back)) return false;
        if (back.ready.isEmpty()) return blocked();
        if (order == Order.LATE || order == Order.EARLY) {
            if (layers == null) {
                long bytes = layerBytes();
                if (!budget.tryReserve(bytes)) { order = Order.BALANCED; return false; }
                memory += bytes;
                layers = new Layers();
            }
            if (layers.advance()) return false;
            // Only a full-length vector with fixed ports supports a cut.
            // A narrow repeated window might lack the opening resources
            // of a longer block, even when the whole order can run.
            if (repetitions.equals(BigInteger.ONE) && layers.done < layers.seen) {
                blockedEndpoint = !batchSensitive;
                budget.note("count_schedule_window", "blocked_endpoint=" + order +
                        "; reached=" + layers.done + "/" + layers.seen);
                return true;
            }
            var side = order == Order.LATE ? back : front;
            fire(side, choose(side), 1);
            return false;
        }
        // Both ends require a choice. Branch on the sparser end and
        // prefer the most underrepresented transition in this period.
        var side = span == 1 && order == Order.PREFIX ? front :
                span == 1 && order == Order.SUFFIX ? back :
                front.ready.cardinality() <= back.ready.cardinality() ? front : back;
        if (span == 1 && order == Order.BALANCED) {
            if (front.steps.isEmpty() && back.steps.isEmpty()) contestedOpening = true;
            if (side == front && back.ready.cardinality() > 1) chosePrefix = true;
            if (side == back && front.ready.cardinality() > 1) choseSuffix = true;
        }
        int best = choose(side);
        int other = side.ready.nextSetBit(0);
        if (other == best) other = side.ready.nextSetBit(best + 1);
        while (other >= 0 && dominates(side, best, other)) {
            budget.check();
            other = side.ready.nextSetBit(other + 1);
            if (other == best) other = side.ready.nextSetBit(best + 1);
        }
        if (other >= 0 && journal == null) {
            long bytes = 192L + 12L * length * span;
            if (budget.tryReserve(bytes)) {
                memory += bytes;
                journal = new Journal(length * span, bytes);
            }
        }
        if (journal != null && other >= 0) journal.branch(other);
        fire(side, best, 1);
        return false;
    }

    // At a contested boundary, two direct conversions of the same
    // materials can be exchanged. Paying less and receiving more first
    // leaves every intermediate prefix at least as well funded. After
    // the second conversion both balances are identical. At the other
    // end, the inputs and outputs exchange roles.
    private static boolean directTransfer(Port[] p) {
        return p.length == 2 && p[0].out == 0 && p[1].in == 0;
    }

    private boolean dominates(Side side, int i, int j) {
        var a = ports[i];
        var b = ports[j];
        if (a.length != 2 || b.length != 2 || a[0].place != b[0].place || a[1].place != b[1].place ||
                a[0].out != 0 || b[0].out != 0 || a[1].in != 0 || b[1].in != 0) return false;
        if (a[0].in == b[0].in && a[1].out == b[1].out) return false;
        return side.reverse ? a[0].in >= b[0].in && a[1].out <= b[1].out
                : a[0].in <= b[0].in && a[1].out >= b[1].out;
    }

    private long layerBytes() { return 384L + 29L * left.length; }

    /**
     * Start at the original endpoint, independently of any prefix/suffix
     * choices. Give each port all positive net gains and ignore competing
     * losses. A recipe's k-th firing still needs its gross debit plus
     * (k-1) of its own net losses. Inductively, every real prefix fits this
     * relaxation. First activation ranks are only an ordering hint.
     *
     * Before ignition -level counts unpaid inputs. Afterwards wait on one
     * binding threshold at a time. It can wake without a grant if a second
     * input is equally tight. At most one queue entry per recipe is live.
     */
    private final class Layers {
        final int[] level = new int[left.length], queue = new int[left.length];
        final int[] covered = new int[left.length];
        final Place[] waiting = new Place[left.length];
        final long[] next = new long[left.length];
        final BitSet leaders = new BitSet(left.length);
        int index, first, last, seen, done, lateUnfinished, highest;
        int wave, endOfWave;
        boolean byCompletion, hasRival;
        Side selection;

        private void offer(int i) {
            if (leaders.isEmpty() || level[i] > highest) {
                leaders.clear();
                highest = level[i];
                hasRival = false;
            }
            if (level[i] == highest) {
                leaders.set(i);
                var p = ports[i];
                hasRival |= directTransfer(p) && p[0].place.transfers > 1 && p[1].place.producers > 1;
            }
        }

        BitSet candidates(Side side) {
            if (byCompletion) return side.ready;
            if (side != selection) {
                selection = side;
                leaders.clear();
            }
            if (leaders.isEmpty()) {
                // At a new maximum identify the whole tier in one pass.
                budget.operations(PlanningBudget.Operation.SCAN, 0, side.ready.cardinality());
                for (int i = side.ready.nextSetBit(0); i >= 0; i = side.ready.nextSetBit(i + 1)) offer(i);
            }
            // Before comparing levels, a direct transfer may dominate
            // another transfer. If a leader can take part, scan all peers.
            // Otherwise, every leader beats every lower rank.
            return hasRival ? side.ready : leaders;
        }

        boolean advance() {
            boolean reverse = order == Order.EARLY;
            if (index < total.length) {
                int i = index++;
                if (total[i] == 0) return true;
                seen++;
                waiting[i] = null;
                covered[i] = 0;
                int missing = 0;
                budget.operations(PlanningBudget.Operation.SCAN, 0, (reverse ? front : back).degree[i]);
                for (int u = portStart(i, reverse), endPort = portEnd(i, reverse); u < endPort; u++) {
                    var v = ports[i][u];
                    var p = v.place;
                    p.offered = p.low + (reverse ? p.tail : p.head);
                    p.threshold = 0;
                    if ((reverse ? v.out : v.in) > p.offered) missing++;
                }
                level[i] = missing == 0 ? 1 : -missing;
                if (missing == 0) queue[last++] = i;
                return true;
            }
            if (first == last) return false;
            // Multiple receipts by one recipe can occur several
            // waves apart. Stamp consumers with the current wave, even
            // when the grant comes from a much earlier starter.
            if (first == endOfWave) {
                endOfWave = last;
                wave++;
            }
            grant(queue[first++ % queue.length], reverse);
            return true;
        }

        private void grant(int i, boolean reverse) {
            int n = total[i];
            if (n > 1) {
                budget.operations(PlanningBudget.Operation.SCAN, 0, (reverse ? front : back).degree[i]);
                for (int u = portStart(i, reverse), end = portEnd(i, reverse); u < end; u++) {
                    var v = ports[i][u];
                    int paid = v.payable(reverse, v.place.offered, n);
                    if (paid < n) {
                        n = paid;
                        waiting[i] = v.place;
                        next[i] = v.nextDebit(reverse, n);
                    }
                }
            }
            if (n == total[i]) done++;
            else waiting[i].threshold = Math.max(waiting[i].threshold, next[i]);
            assert n >= covered[i];
            if (n == covered[i]) return;
            int copies = n - covered[i];
            covered[i] = n;
            budget.operations(PlanningBudget.Operation.SCAN, 0, (reverse ? back : front).degree[i]);
            for (int u = portStart(i, !reverse), endPort = portEnd(i, !reverse); u < endPort; u++) {
                var v = ports[i][u];
                long gain = reverse ? v.in - v.out : v.out - v.in;
                if (gain <= 0) continue;
                var p = v.place;
                var w = reverse ? p.reverse : p.forward;
                if (w == null) continue;
                long before = p.offered;
                // Opening + all positive deltas fits by the check in open().
                long after = before + gain * copies;
                p.offered = after;
                if (Math.max(p.threshold, w.maximum) <= before || w.minimum > after) continue;
                budget.operations(PlanningBudget.Operation.SCAN, 0, w.size);
                for (; w != null; w = w.next) {
                    int j = w.index;
                    if (waiting[j] == p && next[j] <= after) {
                        waiting[j] = null;
                    } else if (before < w.need && w.need <= after && ++level[j] == 0) {
                        level[j] = wave + 1;
                    } else continue;
                    queue[last++ % queue.length] = j;
                }
            }
        }
    }

    private int choose(Side side) {
        // Each end has its own inventory. When building a primitive
        // turn, balance local placements as well as total placements.
        // After a dead end or regrouping, retry with global proportions.
        boolean local = span == 1 && (journal == null || journal.removed == 0);
        var choices = layers == null ? side.ready : layers.candidates(side);
        int best = choices.nextSetBit(0);
        // Membership stays constant throughout this scan. Charge the
        // same number of comparisons with a single budget update.
        budget.charge(choices.cardinality() - 1);
        for (int i = choices.nextSetBit(best + 1); i >= 0; i = choices.nextSetBit(i + 1)) {
            if (dominates(side, i, best)) { best = i; continue; }
            if (dominates(side, best, i)) continue;
            // An alternative often leads straight back to the failed
            // choice. Give other ready actions a chance to release stock.
            if (i == side.postpone) continue;
            if (best == side.postpone) { best = i; continue; }
            if (layers != null && layers.byCompletion) {
                // Compare virtual completion (already placed + 1) / total
                // in exact arithmetic. Both products fit in a signed long.
                long a = (side.placed[i] + 1L) * total[best];
                long b = (side.placed[best] + 1L) * total[i];
                if (a != b) {
                    if (a < b) best = i;
                    continue;
                }
            }
            if (layers != null && layers.level[i] != layers.level[best]) {
                if (layers.level[i] > layers.level[best]) best = i;
                continue;
            }
            long ratio = (long) left[i] * total[best] - (long) left[best] * total[i];
            if (local)
                ratio += (long) side.placed[best] * total[i] - (long) side.placed[i] * total[best];
            if (ratio == 0) ratio = Integer.compare(side.conflicts[best], side.conflicts[i]);
            if (ratio == 0) ratio = Integer.compare(side.degree[i], side.degree[best]);
            // At the suffix, equal input degrees leave only output-only
            // keys to compare. Prefer committing fewer such balances;
            // the competing prefix can still use the other receipts.
            if (ratio == 0 && side.reverse && order == Order.BALANCED)
                ratio = Integer.compare(ports[best].length, ports[i].length);
            if (ratio > 0) best = i;
        }
        if (!protectsReturns(side, best)) {
            for (int i = side.ready.nextSetBit(0); i >= 0; i = side.ready.nextSetBit(i + 1)) {
                if (i != best && protectsReturns(side, i)) return i;
            }
        }
        // On the first balanced pass, placing a producer's final batch at
        // the end can strand a second producer just below its output threshold.
        // Prefer a competing conversion that leaves those receipts available.
        // Transfers, catalyst returns and journal retries have their own order.
        if (side == back && order == Order.BALANCED && local && left[best] == 1 &&
                repetitions.equals(BigInteger.ONE) && !model.recipes.get(best).hasInputReturns() &&
                back.ready.cardinality() > 1 && displacesWriter(best)) {
            int alternative = -1;
            for (int i = back.ready.nextSetBit(0); i >= 0; i = back.ready.nextSetBit(i + 1)) {
                budget.check();
                if (i == best || back.conflicts[i] > back.conflicts[best] || directTransfer(ports[i]) ||
                        model.recipes.get(i).hasInputReturns() || !protectsReturns(back, i) || displacesWriter(i)) continue;
                if (alternative < 0 || (long) left[i] * total[alternative] > (long) left[alternative] * total[i])
                    alternative = i;
            }
            if (alternative >= 0) return alternative;
        }
        return best;
    }

    // Ordinary producers only. A reverse step debits the whole output.
    private boolean displacesWriter(int i) {
        for (int u = portStart(i, true); u < ports[i].length; u++) {
            budget.check();
            var v = ports[i][u];
            var p = v.place;
            if (p.out <= p.last || p.suppliers <= 1) continue;
            long after = p.last - v.out;
            if (p.reverse.maximum <= p.last && p.reverse.minimum > after) return true;
            for (var w = p.reverse; w != null && w.maximum > after && w.minimum <= p.last; w = w.next) {
                budget.check();
                if (left[w.index] > (w.index == i ? 1 : 0) && w.need <= p.last && w.need > after) return true;
            }
        }
        return false;
    }

    private boolean protectsReturns(Side side, int i) {
        if (!side.sensitive[i]) return true;
        for (int u = portStart(i, side.reverse), endPort = portEnd(i, side.reverse); u < endPort; u++) {
            var v = ports[i][u];
            budget.check();
            var p = v.place;
            var h = p.hold;
            if (h == null) continue;
            long loss = side.reverse ? v.out - v.in : v.in - v.out;
            if (loss <= 0) continue;
            // If even the cheapest non-depleting operation cannot
            // start, there is no way to replenish this material.
            long seed = side.reverse ? h.reverse : h.forward;
            if (seed != Long.MAX_VALUE && (side.reverse ? p.last : p.first) - loss < seed
                    && left[side.reverse ? h.decrease : h.increase] > 0) return false;
            // Even if all gains arrived before any more losses, the
            // largest outstanding returned batch must still fit.
            if (h.peak - loss < h.gross && left[h.largest] > (h.largest == i ? 1 : 0)) return false;
        }
        return true;
    }

    private void releaseLayers() {
        layers = null;
        order = Order.BALANCED;
        budget.release(layerBytes());
        memory -= layerBytes();
    }

    private boolean nextDirection() {
        boolean reachable = layers.seen > 0 && layers.done == layers.seen;
        // If reversing direction left more recipes unfinished despite
        // reaching every layer, try spacing starts across the period.
        // Reuse the reverse levels for ties. This is still a forward
        // simulation with the original debits, stock and request accounting.
        if (order == Order.EARLY && reachable && !layers.byCompletion &&
                unfinished > layers.lateUnfinished && !repetitions.equals(BigInteger.ONE)) {
            layers.byCompletion = true;
            return restart(1);
        }
        if (reachable) relaxedOpenings++;
        if (order == Order.LATE) {
            layers.lateUnfinished = unfinished;
            order = Order.EARLY;
            layers.wave = layers.endOfWave = 0;
            layers.selection = null;
            layers.done = layers.seen = layers.index = layers.first = layers.last = 0;
        } else releaseLayers();
        return restart(1);
    }

    // Only a word paid entirely from the stalled end can be repeated
    // against that end's opening without also guessing an opposite word.
    private Side paidEnd() {
        var end = front.ready.isEmpty() ? front : back;
        return !end.steps.isEmpty() && (end.reverse ? front : back).steps.isEmpty() ? end : null;
    }

    private boolean blocked() {
        if (layers != null) {
            if (span > 1) return true;
            var end = paidEnd();
            if (maxSpan == 1 || end != (order == Order.EARLY ? front : back)) return nextDirection();
            expansion = new Expansion(end);
            return false;
        }
        if (order == Order.LATE) order = Order.BALANCED;
        boolean primitive = span == 1 && order == Order.BALANCED;
        if (primitive && !stalled) {
            // Measure before rewinds change the size of the gap. If both
            // ends are already longer than the number of distinct recipes
            // still needed, prefer closing that gap to more restarts.
            stalled = true;
            nearEnd = unfinished <= Math.min(front.steps.size(), back.steps.size());
            favorPrefix = !nearEnd && back.steps.size() > front.steps.size();
        }
        // Local replacements on the longer suffix may keep losing ground.
        // Switch ends only after a repair has actually receded.
        boolean switchEnds = primitive && choseSuffix && favorPrefix && journal != null
                && journal.removed > 0 && journal.depth < journal.furthest;
        if (journal != null && !switchEnds && journal.rewind()) return false;
        if (span != 1) return true;
        if (access != null) {
            budget.release(access.bytes);
            memory -= access.bytes;
            access = null;
        }
        if (primitive && choseSuffix && (!chosePrefix || favorPrefix)) {
            order = Order.PREFIX;
            return restart(1);
        }
        // Without a forced opening, choices at either end can consume
        // another firing's only startup stock. Try a forward closure if
        // the first pass encountered such a fork before nearing completion.
        if ((primitive || order == Order.PREFIX) && contestedOpening && !nearEnd && (chosePrefix || choseSuffix)) {
            long bytes = 512L + 8L * left.length;
            if (budget.tryReserve(bytes)) {
                memory += bytes;
                access = new Access(bytes);
                order = Order.ACCESS;
                return restart(1);
            }
        }
        if (chosePrefix && order != Order.SUFFIX) {
            order = Order.SUFFIX;
            return restart(1);
        }
        if (maxSpan == 1) return true;
        expansion = new Expansion(journal == null && order != Order.ACCESS ? paidEnd() : null);
        return false;
    }

    /**
     * When both boundaries were contested, a different consumer of the
     * same stock may let the other actions start. Record only the suffix
     * following the first fork. A successful greedy order pays no second
     * scan of the ports. Stop starting rewinds after one block's worth
     * of removals, leaving room for a wider block or another count vector.
     * This is a proposal, never a proof that an order is impossible.
     */
    private final class Journal {
        final long bytes;
        final int[] path, runs, alternatives;
        int depth, branches, removed, furthest, pivot, previousDepth;
        OpeningClosure openingTrial;
        boolean undoing;
        int directFrontier;

        Journal(int size, long bytes) {
            this.bytes = bytes;
            path = new int[size];
            runs = new int[size];
            alternatives = new int[size];
        }

        void branch(int other) {
            alternatives[depth] = other + 1;
            branches++;
        }

        void record(Side side, int i, int n) {
            path[depth] = side.reverse ? -i - 1 : i + 1;
            runs[depth++] = n;
        }

        boolean rewind() {
            previousDepth = depth;
            undoing = branches > 0 && removed < path.length;
            openingTrial = null;
            // Revisit an expanded block only after extending the
            // placed sequence. Ordinary retries remain available.
            if (undoing && (span == 1 || depth > furthest)) {
                furthest = Math.max(furthest, depth);
                if (reach == null) {
                    long bytes = 320L + 25L * left.length;
                    if (budget.tryReserve(bytes)) {
                        memory += bytes;
                        reach = new OpeningClosure();
                    }
                }
                if (reach != null) {
                    openingTrial = reach;
                    reach.start(front.ready.isEmpty() ? front : back);
                }
            }
            return undoing;
        }

        boolean undo() {
            if (pivot != 0) {
                if (openingTrial.advance()) return false;
                int mark = pivot;
                pivot = 0;
                return alternative(mark < 0 ? back : front, Math.abs(mark) - 1);
            }
            int mark = path[--depth];
            int i = Math.abs(mark) - 1;
            int n = runs[depth];
            removed++;
            var side = mark < 0 ? back : front;
            side.placed[i] -= n;
            side.steps.remove(side.steps.size() - 1);
            if (openingTrial != null) openingTrial.restore(side, i, n);
            move(side, i, -n, openingTrial);
            if (left[i] == 0) unfinished++;
            left[i] += n;
            front.dirty.set(i);
            back.dirty.set(i);

            if (alternatives[depth] == 0) return false;
            if (openingTrial != null) {
                pivot = mark;
                return false;
            }
            return alternative(side, i);
        }

        private boolean alternative(Side side, int i) {
            int other = alternatives[depth] - 1;
            alternatives[depth] = 0;
            branches--;
            if (openingTrial != null && openingTrial.missing > 0) {
                if (branches > 0) return false;
                undoing = false;
                return blocked();
            }
            openingTrial = null;
            int next = competitor(side, i, other);
            // Prefer a competing debit. A different ready firing can
            // enable one indirectly, even when a wider block is possible.
            // After a direct retry require progress past its failed suffix
            // before spending more of this journal on indirect alternatives.
            if (next >= 0) directFrontier = previousDepth;
            else if (depth >= directFrontier && !followedBy(side, other)) next = other;
            else if (branches > 0) return false;
            else {
                undoing = false;
                return blocked();
            }
            undoing = false;
            side.postpone = i;
            fire(side, next, 1);
            return false;
        }

        // Merely changing the order of two adjacent firings often
        // returns to the same stock. This is a search preference only.
        private boolean followedBy(Side side, int other) {
            return depth + 1 < previousDepth && path[depth + 1] == (side.reverse ? -other - 1 : other + 1);
        }

        private int competitor(Side side, int i, int other) {
            int best = -1;
            for (int u = portStart(i, side.reverse), endPort = portEnd(i, side.reverse); u < endPort; u++) {
                var port = ports[i][u];
                budget.check();
                var p = port.place;
                if (side.reverse ? port.out <= port.in || p.out <= p.last : port.in <= port.out || p.in <= p.first)
                    continue;
                for (var w = side.reverse ? p.reverse : p.forward; w != null; w = w.next) {
                    budget.check();
                    int k = w.index;
                    if (k == i || left[k] == 0 || best >= 0 && k >= best || dominates(side, i, k)) continue;
                    // The ready sets may still contain invalidations.
                    // Only the saved alternative is known to have been
                    // enabled at this exact prefix and suffix.
                    if (k == other || enabled(side, k)) best = k;
                }
            }
            return best;
        }

        private boolean enabled(Side side, int i) {
            for (int u = portStart(i, side.reverse), endPort = portEnd(i, side.reverse); u < endPort; u++) {
                var port = ports[i][u];
                budget.check();
                if (side.reverse ? port.out > port.place.last : port.in > port.place.first) return false;
            }
            return true;
        }
    }

    /**
     * Incremental optimistic closure while retracting a failed order.
     * The stalled end starts with no enabled action. Restoring a step
     * there makes its executions possible again. Restoring one at the
     * other end merely adds a requirement. Credit all positive receipts
     * that can be reached, but never charge another consumer for them.
     * If some actions are still blocked, even this generous inventory
     * cannot schedule that branch. This only orders local retries and
     * never cuts the integer search or certifies an executable plan.
     */
    private final class OpeningClosure {
        final BitSet dirty = new BitSet(left.length);
        final int[] seen = new int[left.length], covered = new int[left.length];
        final Place[] blocked = new Place[left.length];
        final long[] threshold = new long[left.length];
        Side stuck;
        int epoch, missing;

        void start(Side side) {
            stuck = side;
            epoch++;
            missing = unfinished;
            dirty.clear();
        }

        private int count(int i) { return seen[i] == epoch ? covered[i] : 0; }

        private long stock(Place p) {
            return (stuck.reverse ? p.last : p.first) + (p.epoch == epoch ? p.offered : 0);
        }

        void restore(Side side, int i, int n) {
            int prior = count(i);
            if (side != stuck && prior == left[i]) missing++;
            covered[i] = side == stuck ? prior + n : prior;
            seen[i] = epoch;
            blocked[i] = null;
            dirty.set(i);
        }

        void restore(Place p, long amount) {
            // Undoing a net receipt decreases actual stock, but the
            // restored firing immediately supplies the same credit.
            if (amount < 0) credit(p, -amount);
            else if (amount > 0) wake(p);
        }

        private void credit(Place p, long amount) {
            // Remaining positive credits plus actual stock cannot exceed
            // the all-outputs-paid bound checked when opening the block.
            p.offered = (p.epoch == epoch ? p.offered : 0) + amount;
            p.epoch = epoch;
        }

        private void wake(Place p) {
            var head = stuck.reverse ? p.reverse : p.forward;
            long available = stock(p);
            if (head == null || available < head.minimum) return;
            for (var w = head; w != null; w = w.next) {
                budget.check();
                int i = w.index;
                if (w.need <= available && count(i) < left[i] && (seen[i] != epoch ||
                        blocked[i] == null || blocked[i] == p && available >= threshold[i])) dirty.set(i);
            }
        }

        boolean advance() {
            if (missing == 0) return false;
            int i = dirty.nextSetBit(0);
            if (i < 0) return false;
            dirty.clear(i);
            int before = count(i);
            if (before < left[i]) visit(i, before);
            return true;
        }

        private void visit(int i, int before) {
            seen[i] = epoch;
            covered[i] = before;
            int n = left[i];
            for (int u = portStart(i, stuck.reverse), endPort = portEnd(i, stuck.reverse); u < endPort; u++) {
                var port = ports[i][u];
                budget.check();
                int paid = port.payable(stuck.reverse, stock(port.place), n);
                if (paid < n) {
                    n = paid;
                    blocked[i] = port.place;
                    threshold[i] = port.nextDebit(stuck.reverse, n);
                    if (n <= before) return;
                }
            }
            // Once a second batch can start, grant the rest optimistically.
            // This prevents long growth loops in a single undo operation.
            if (before > 0) n = left[i];
            covered[i] = n;
            if (n == left[i] && --missing == 0) return;
            for (int u = portStart(i, !stuck.reverse), endPort = portEnd(i, !stuck.reverse); u < endPort; u++) {
                var port = ports[i][u];
                budget.check();
                long gain = stuck.reverse ? port.in - port.out : port.out - port.in;
                if (gain <= 0) continue;
                credit(port.place, (n - before) * gain);
                wake(port.place);
            }
        }
    }

    /**
     * A one-sided restart when allocating the same transition to two ends
     * could not settle a conflict. Preserve access to outstanding inputs.
     * If a withdrawal disables another recipe's input, credit every
     * reachable positive yield, without debiting competing withdrawals.
     * Until a previously unreachable action fires we need not retest a
     * rejected choice. Only actual, fully paid firings enter the word.
     */
    private final class Access {
        private final BitSet dirty = new BitSet(left.length), credited = new BitSet(left.length);
        private final BitSet deferred = new BitSet(left.length), safe = new BitSet(left.length);
        private final long bytes;
        private int proposal = -1, missing, version;

        Access(long bytes) { this.bytes = bytes; }

        private void paid(int i) {
            if (!deferred.isEmpty() && !safe.get(i)) deferred.clear();
        }

        private boolean pick() {
            int best = -1;
            for (int i = front.ready.nextSetBit(0); i >= 0; i = front.ready.nextSetBit(i + 1)) {
                budget.check();
                if (deferred.get(i)) continue;
                if (best < 0) { best = i; continue; }
                long ratio = (long) left[i] * total[best] - (long) left[best] * total[i];
                if (ratio > 0 || ratio == 0 && front.degree[i] > front.degree[best]) best = i;
            }
            if (best < 0) return blocked();
            // The undo closure uses positive epochs. This single forward
            // attempt uses negative ones in the same temporary fields.
            version--;
            missing = 0;
            for (var v : ports[best]) {
                budget.check();
                var p = v.place;
                long delta = v.out - v.in;
                p.epoch = version;
                p.offered = delta;
                p.threshold = 0;
                if (delta >= 0 || p.consumers <= 1 || p.in <= p.first || p.first + delta >= p.forward.maximum)
                    continue;
                for (var w = p.forward; w != null; w = w.next) {
                    budget.check();
                    if (w.index != best && left[w.index] != 0 && w.need <= p.first && w.need > p.first + delta)
                        p.threshold = Math.max(p.threshold, w.need);
                }
                if (p.threshold > 0) missing++;
            }
            if (missing == 0) fire(front, best, 1);
            else {
                proposal = best;
                credited.clear();
                dirty.clear();
                dirty.or(front.ready);
                if (left[best] == 1) dirty.clear(best);
                for (var v : ports[best]) {
                    budget.check();
                    if (v.out > v.in) wake(v.place, v.place.first);
                }
            }
            return false;
        }

        private long available(Place p) {
            return p.first + (p.epoch == version ? p.offered : 0);
        }

        private void wake(Place p, long before) {
            if (p.forward == null || p.forward.maximum <= before) return;
            long after = available(p);
            for (var w = p.forward; w != null; w = w.next) {
                budget.check();
                int i = w.index;
                if (w.need > before && w.need <= after && left[i] > (i == proposal ? 1 : 0) && !credited.get(i))
                    dirty.set(i);
            }
        }

        private void advance() {
            int i = dirty.nextSetBit(0);
            if (i < 0) {
                // Credit is optimistic. While every paid recipe was in
                // every failed closure, it has only spent or realized
                // already credited stock. Otherwise reconsider all choices.
                if (deferred.isEmpty()) {
                    safe.clear();
                    safe.or(credited);
                } else safe.and(credited);
                deferred.set(proposal);
                proposal = -1;
                return;
            }
            dirty.clear(i);
            for (int u = portStart(i, false), endPort = portEnd(i, false); u < endPort; u++) {
                var v = ports[i][u];
                budget.check();
                if (v.in > available(v.place)) return;
            }
            credited.set(i);
            for (int u = portStart(i, true), endPort = portEnd(i, true); u < endPort; u++) {
                var v = ports[i][u];
                budget.check();
                if (v.in >= v.out) continue;
                var p = v.place;
                long before = available(p);
                long credit = (v.out - v.in) * (left[i] - (i == proposal ? 1 : 0));
                if (p.epoch != version) {
                    p.epoch = version;
                    p.offered = p.threshold = 0;
                }
                p.offered += credit;
                if (p.threshold > before && p.threshold <= before + credit && --missing == 0) {
                    fire(front, proposal, 1);
                    proposal = -1;
                    return;
                }
                wake(p, before);
            }
        }
    }

    /**
     * Repeat the paid word before resuming its directional order. For a
     * place whose opening is low + d and current balance is x, k copies
     * start at low + kd and end at low + k(x - low). The extra balance
     * before every withdrawal is affine in the copy number, from
     * (k - 1)d to (k - 1)(x - low). Only the last can be negative.
     */
    private boolean lift(Side side, int k) {
        for (var p : places.values()) {
            budget.check();
            if (Math.max(p.baseIn, p.baseOut) > (Long.MAX_VALUE - p.low) / k) return false;
            long end = side.reverse ? p.last : p.first;
            if (end < p.low && p.spare / (p.low - end) < k - 1L) return false;
        }
        long bytes = 256L + 128L * length * (k - 1L);
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        programBytes += bytes;

        for (var p : places.values()) {
            budget.check();
            p.first = p.low + k * (p.first - p.low);
            p.last = p.low + k * (p.last - p.low);
            p.in *= k;
            p.out *= k;
            if (p.hold != null) p.hold.peak = p.low + k * (p.hold.peak - p.low);
        }
        budget.charge((side.reverse ? 2L : 1L) * side.steps.size());
        if (side.reverse) Collections.reverse(side.steps);
        var body = new PlanStep.Sequence(side.steps);
        reset(front);
        reset(back);
        side.steps.add(new PlanStep.Repeat(body, k));
        for (int i = 0; i < left.length; i++) {
            budget.check();
            side.placed[i] = (total[i] - left[i]) * k;
            left[i] *= k;
        }
        span = k;
        budget.note("count_schedule_window", "lifted=" + k + "; period=" + length * k);
        return true;
    }

    boolean widening() {
        return expansion != null && expansion.paidSpan > 0;
    }

    /**
     * A primitive multiset need not be an executable period. For a block
     * of k multisets the lowest opening is low + k * max(in-out, 0).
     * Reverse the sign for the end. Give every reachable recipe all its
     * positive net outputs k times without debiting anything. When this
     * optimistic closure stalls, jump to the first k that could unlock an
     * action. Neither closure is evidence of physical feasibility.
     */
    private final class Expansion {
        private int index, lower = 1, next = maxSpan + 1, divisor = 2;
        private Side side = front;
        private boolean moved, pending;
        private Side prefix;
        private int firstOpening = maxSpan + 1, paidSpan;

        Expansion(Side prefix) {
            this.prefix = prefix;
            // The two activation passes already closed this relaxation
            // at span one. Still try the actual paid prefix above.
            if (relaxedOpenings == 2) side = null;
            front.ready.clear();
            back.ready.clear();
        }

        boolean step() {
            if (paidSpan > 0) {
                if (layers == null) return restart(paidSpan);
                expansion = null;
                if (lift(prefix, paidSpan)) return false;
                return nextDirection();
            }
            if (prefix != null) {
                if (index < left.length) {
                    if (left[index] > 0) paidOpening(index);
                    index++;
                    return false;
                }
                if (firstOpening > 1 && firstOpening <= maxSpan) {
                    paidSpan = firstOpening;
                    return false;
                }
                if (layers != null) {
                    expansion = null;
                    return nextDirection();
                }
                prefix = null;
                index = 0;
            }
            if (side == null) {
                if (lower > 1) return restart(lower);
                // Both optimistic closures already work at k=1. Try
                // the smallest exact grouping for the contested stock.
                if (divisor > maxSpan) return true;
                if (BigInteger.valueOf((long) divisor * divisor).compareTo(repetitions) > 0)
                    return repetitions.compareTo(BigInteger.valueOf(maxSpan)) > 0 || restart(repetitions.intValueExact());
                if (repetitions.remainder(BigInteger.valueOf(divisor)).signum() == 0) return restart(divisor);
                divisor++;
                return false;
            }
            if (index < counts.length) {
                int i = index++;
                if (ports[i] != null && !side.ready.get(i)) visit(i);
                return false;
            }
            if (!pending) side = side.reverse ? null : back;
            else if (!moved) {
                if (next > maxSpan) return true;
                lower = next;
            }
            index = 0;
            next = maxSpan + 1;
            moved = pending = false;
            return false;
        }

        // Scaling this prefix by k leaves low + k * (current - low)
        // of each material. Intersect the integer ranges funding the next
        // action, including upper bounds from depleting materials. This
        // proposes a block length only. Rebuild and verify the entire word.
        private void paidOpening(int i) {
            int start = 1;
            long end = firstOpening - 1;
            for (var port : ports[i]) {
                budget.check();
                var p = port.place;
                long deficit = (prefix.reverse ? port.out : port.in) - p.low;
                long net = (prefix.reverse ? p.last : p.first) - p.low;
                if (deficit > 0) {
                    if (net <= 0 || (deficit - 1) / net >= end) return;
                    start = Math.max(start, 1 + (int) ((deficit - 1) / net));
                } else if (net < 0) {
                    end = Math.min(end, -deficit / -net);
                    if (end < start) return;
                }
            }
            firstOpening = start;
        }

        private void visit(int i) {
            int required = 1;
            for (int u = portStart(i, side.reverse), endPort = portEnd(i, side.reverse); u < endPort; u++) {
                var port = ports[i][u];
                budget.check();
                var p = port.place;
                long deficit = (side.reverse ? port.out : port.in) - p.low;
                if (deficit <= 0) continue;
                long growth = side.reverse ? p.tail : p.head;
                if (growth == 0 || (deficit - 1) / growth >= maxSpan) { required = maxSpan + 1; break; }
                required = Math.max(required, 1 + (int) ((deficit - 1) / growth));
            }
            if (required > lower) {
                pending = true;
                next = Math.min(next, required);
                return;
            }
            moved = true;
            side.ready.set(i);
            // Each incidence contributes once. Growth is bounded by
            // max(baseIn, baseOut), already checked at indexing time.
            for (int u = portStart(i, !side.reverse), endPort = portEnd(i, !side.reverse); u < endPort; u++) {
                var port = ports[i][u];
                budget.check();
                if (side.reverse) port.place.tail += total[i] * Math.max(0L, port.in - port.out);
                else port.place.head += total[i] * Math.max(0L, port.out - port.in);
            }
        }
    }

    private boolean restart(int size) {
        // A non-divisor k also requires a last word of k + (n mod k)
        // turns. If that word tiles the entire run it alone suffices.
        // Probe it at the same conservative endpoint inventory.
        if (span == 1 && size > 1 && size < maxSpan && bulk == null) {
            budget.operation(PlanningBudget.Operation.INTEGER, repetitions.bitLength());
            long tail = size + repetitions.remainder(BigInteger.valueOf(size)).longValueExact();
            if (tail > size && tail <= maxSpan && repetitions.remainder(BigInteger.valueOf(tail)).signum() == 0)
                size = (int) tail;
        }
        if (size > maxSpan) return true;
        if (journal != null) {
            budget.release(journal.bytes);
            memory -= journal.bytes;
            journal = null;
        }
        long bytes = 128L * length * (bulk == null ? size - span : size);
        if (!budget.tryReserve(bytes)) return true;
        memory += bytes;
        programBytes += bytes;
        // A non-divisible repeat needs a separately paid final block.
        if (layers != null && size > 1) releaseLayers();
        span = size;
        budget.note("count_schedule_window", "span=" + span + "; period=" + length * span);
        expansion = null;
        opening = null;
        scanning = false;
        cursor = unfinished = 0;
        reset(front);
        reset(back);
        return false;
    }

    private void reset(Side side) {
        budget.charge(side.steps.size());
        side.steps.clear();
        side.postpone = -1;
        Arrays.fill(side.placed, 0);
        side.ready.clear();
        side.dirty.set(0, counts.length);
    }

    private boolean index(int i) {
        var recipe = model.recipes.get(i);
        batchSensitive |= recipe.batchSensitiveInputs();
        int n = total[i] = left[i] = counts[i].divide(repetitions).intValueExact();
        unfinished++;
        front.dirty.set(i);
        back.dirty.set(i);
        var list = new ArrayList<Port>();
        for (var e : recipe.inputs().entrySet()) {
            budget.check();
            if (model.external.contains(e.getKey())) continue;
            if (!add(list, i, n, e.getKey(), e.getValue(), recipe.outputs().getOrDefault(e.getKey(), 0L))) return false;
        }
        for (var e : recipe.outputs().entrySet()) {
            budget.check();
            if (!recipe.inputs().containsKey(e.getKey()) && !model.external.contains(e.getKey()) &&
                    !add(list, i, n, e.getKey(), 0, e.getValue())) return false;
        }
        ports[i] = list.toArray(Port[]::new);
        if (directTransfer(ports[i])) ports[i][0].place.transfers++;
        return true;
    }

    private boolean add(List<Port> list, int i, int n, K key, long in, long out) {
        var p = places.computeIfAbsent(key, k -> new Place());
        if (in > (Long.MAX_VALUE - p.in) / n || out > (Long.MAX_VALUE - p.out) / n) return false;
        p.in += in * n;
        p.out += out * n;
        if (in > 0 && out > 0 && p.hold == null) p.hold = new ReturnStock(p);
        if (p.hold != null) p.hold.add(i, in, out, n);
        if (in > 0) {
            p.consumers++;
            p.forward = new Watch(i, in, p.forward);
        }
        if (out > 0) {
            p.suppliers++;
            p.reverse = new Watch(i, out, p.reverse);
        }
        if (p.suppliers > 0 && p.consumers > 0 && (p.suppliers > 1 || p.consumers > 1)) shared = true;
        // Inputs are indexed first. Partition the growing prefix into
        // debits and returns before appending any receipt-only entries.
        // Thus the forward inputs are a prefix and the reverse a suffix.
        var port = new Port(p, in, out);
        if (in > 0) back.degree[i]++;
        if (out > 0) front.degree[i]++;
        else if (front.degree[i] != 0) port = list.set(list.size() - front.degree[i], port);
        list.add(port);
        return true;
    }

    private boolean open(Map.Entry<K, Place> e) {
        var p = e.getValue();
        if (order != Order.LATE) {
            p.spare = Long.MAX_VALUE;
            if (Math.max(p.baseIn, p.baseOut) > (Long.MAX_VALUE - p.low) / span) return false;
            p.consumers = p.users;
            p.suppliers = p.producers;
            p.in = p.baseIn * span;
            p.out = p.baseOut * span;
            p.first = p.low + Math.max(0L, p.in - p.out);
            p.last = p.low + Math.max(0L, p.out - p.in);
            if (p.hold != null) p.hold.peak = p.first + p.out - p.hold.refund * span;
            return true;
        }
        var stock = PlanningInventory.exactAmount(model.stock, e.getKey());
        // An identical period is executable at every start iff it is
        // executable at the componentwise minimum of those starts. With
        // net loss d the last start is the low one, at S - (g - 1)d.
        if (p.in > p.out && !repetitions.equals(BigInteger.ONE)) {
            budget.check();
            stock = stock.subtract(repetitions.subtract(BigInteger.ONE).multiply(BigInteger.valueOf(p.in - p.out)));
        }
        if (stock.signum() < 0 || stock.bitLength() > 63) return false;
        p.first = stock.longValue();
        // This single bound protects all intermediate additions at both ends.
        if (p.out > Long.MAX_VALUE - p.first || p.first + p.out < p.in) return false;
        p.last = p.first + p.out - p.in;
        if (p.hold != null) p.hold.peak = p.first + p.out - p.hold.refund;
        p.users = p.consumers;
        p.producers = p.suppliers;
        p.baseIn = p.in;
        p.baseOut = p.out;
        p.low = Math.min(p.first, p.last);
        p.head = p.first - p.low;
        p.tail = p.last - p.low;
        return true;
    }

    private int portStart(int i, boolean reverse) { return reverse ? ports[i].length - front.degree[i] : 0; }
    private int portEnd(int i, boolean reverse) { return reverse ? ports[i].length : back.degree[i]; }

    private boolean consider(Side side) {
        int i = side.dirty.nextSetBit(0);
        if (i < 0) return false;
        side.dirty.clear(i);
        if (left[i] == 0) return true;
        int amount = left[i], conflicts = 0;
        boolean sensitive = false;
        int first = portStart(i, side.reverse), stop = portEnd(i, side.reverse);
        for (int j = first; j < stop; j++) {
            var port = ports[i][j];
            var p = port.place;
            long need = side.reverse ? port.out : port.in;
            long gain = side.reverse ? port.in : port.out;
            long stock = side.reverse ? p.last : p.first;
            if (stock < need) {
                budget.charge(j - first + 1);
                side.waiting[i] = p;
                side.ready.clear(i);
                if (layers != null && side == layers.selection) layers.leaders.clear(i);
                return true;
            }
            if (need <= gain) continue;
            long loss = need - gain;
            if (p.hold != null && p.hold.atRisk(side.reverse, i, p.low, gain)) sensitive = true;
            if ((amount - 1L) * loss > stock - need) amount = 1 + (int) ((stock - need) / loss);
            // No other remaining consumer, or enough to pay *all*
            // withdrawals even without receipts: no scheduling competition.
            if (side.reverse ? p.suppliers > 1 && p.out > stock : p.consumers > 1 && p.in > stock)
                conflicts++;
        }
        if (stop > first) budget.charge(stop - first);
        side.waiting[i] = null;
        if (conflicts == 0) fire(side, i, amount);
        else {
            side.ready.set(i);
            // When the last leader leaves, rebuild on demand. A new
            // arrival alone may be below the best surviving level.
            if (layers != null && side == layers.selection && !layers.leaders.isEmpty()) layers.offer(i);
            side.conflicts[i] = conflicts;
            side.sensitive[i] = sensitive;
        }
        return true;
    }

    private void fire(Side side, int i, int n) {
        if (access != null) access.paid(i);
        if (journal != null) journal.record(side, i, n);
        if (side.postpone == i) side.postpone = -1;
        side.placed[i] += n;
        left[i] -= n;
        if (left[i] == 0) {
            front.ready.clear(i);
            if (layers != null) layers.leaders.clear(i);
            back.ready.clear(i);
            front.dirty.clear(i);
            back.dirty.clear(i);
            unfinished--;
        }
        // A partially paid recipe stays enabled until a watched stock
        // threshold or competition boundary changes. Undo dirties both.
        move(side, i, n, null);
        side.steps.add(new PlanStep.Batch(model.recipes.get(i).id(), n));
    }

    // An undo has a negative run count. Both moves cross the same
    // stock thresholds, including when a competitor reappears.
    private void move(Side side, int i, int runs, OpeningClosure restore) {
        int direction = runs > 0 ? 1 : -1;
        budget.charge(ports[i].length);
        for (var port : ports[i]) {
            var p = port.place;
            long first = p.first, last = p.last;
            boolean forward = p.consumers > 1 && p.in > first;
            boolean reverse = p.suppliers > 1 && p.out > last;
            p.in -= runs * port.in;
            p.out -= runs * port.out;
            if (left[i] == 0) {
                if (port.in > 0) p.consumers -= direction;
                if (port.out > 0) p.suppliers -= direction;
            }
            long loss = side.reverse ? port.out - port.in : port.in - port.out;
            if (p.hold != null && loss > 0) p.hold.peak -= runs * loss;
            if (side.reverse) p.last -= runs * loss;
            else p.first -= runs * loss;
            // A batch pays the gross debit before each refund. The lowest
            // post-debit stock occurs at its first or last firing.
            if (order == Order.EARLY || order == Order.LATE)
                p.spare = Math.min(p.spare, side.reverse ? Math.min(last - port.out, p.last - port.in)
                        : Math.min(first - port.in, p.first - port.out));
            if (restore != null && restore.stuck == side) restore.restore(p, -runs * loss);
            if (p.consumers > 0)
                front.changed(p, p.forward, first, p.first, forward != (p.consumers > 1 && p.in > p.first), left, budget);
            if (p.suppliers > 0)
                back.changed(p, p.reverse, last, p.last, reverse != (p.suppliers > 1 && p.out > p.last), left, budget);
        }
    }

    boolean blockedEndpoint() { return blockedEndpoint; }

    PlanStep result() { return result; }

    // The encoded word outlives the two search frontiers.
    long takeProgram() {
        long bytes = programBytes;
        memory -= bytes;
        programBytes = 0;
        return bytes;
    }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
    }
}
