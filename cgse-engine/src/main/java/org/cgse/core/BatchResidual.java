// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.cgse.core.PlanningBudget.Operation.SCAN;

/**
 * A bounded subset-sum proposal around the nearest priority prefix.
 * Grow outward from its boundary. At each layer test only paths using
 * the newly introduced flip. Restore the original debits while walking
 * reachable predecessors, not just the first arithmetical match.
 *
 * If output amounts dwarf the residual, remove their common offset and
 * match equal-cardinality exchanges. Limits on the offset, displacement
 * and number of open exchanges restrict proposals only.
 */
final class BatchResidual {
    interface Lots {
        long units(int i);
        boolean take(int i);
        void undo(int i);
        boolean reserve(long bytes);
    }

    private static final class Layer {
        final BigInteger[] before;
        final int index, direction;
        final long delta;
        int choice;

        Layer(BigInteger[] before, int index, int direction, long delta) {
            this.before = before;
            this.index = index;
            this.direction = direction;
            this.delta = delta;
        }
    }

    private final PlanningBudget budget;
    private final Lots lots;
    private final int size, bits, width;
    private int radius, band;
    private final long divisor, base, range;
    private final List<Layer> layers = new ArrayList<>();
    private int split, paid, balance, goal, depth = -1;
    private long remainder;
    private BigInteger mask;
    private BigInteger[] live;
    private boolean matched;

    static int width(long incidences, int size) {
        return (bits(incidences, size) / 5 - 1) / 2;
    }

    private static int bits(long incidences, int size) {
        return (int) Math.min(Integer.MAX_VALUE - 1L, 128L * Byte.SIZE * Math.max(1, incidences / size));
    }

    BatchResidual(long amount, Lots lots, int size, long minimum, long maximum,
                  long gcd, long differences, long incidences, PlanningBudget budget) {
        this.budget = budget;
        this.lots = lots;
        this.size = size;
        remainder = amount;
        // Budget the label bits like the original incidence array (128 bytes
        // per input). Start with room for two open exchanges either way.
        bits = bits(incidences, size);
        width = width(incidences, size);
        if (differences > 0 && maximum / gcd > width) {
            divisor = differences;
            base = minimum + (maximum - minimum) / divisor / 2 * divisor;
        } else {
            divisor = gcd;
            base = 0;
        }
        // A signed sum cannot move farther than the sum of absolute
        // column changes. Spend spare bits on more open exchanges.
        long step = (maximum - base) / divisor;
        range = Math.min(step, bits) * size;
    }

    void fundedPrefix(int count) { paid = split = count; }

    boolean step() {
        budget.check();
        if (live == null) return open();
        if (depth >= 0) return recover();
        if (layers.size() == size) return true;
        return extend();
    }

    private boolean open() {
        if (split < size && remainder > 0) {
            long after = remainder - lots.units(split);
            if (after >= -remainder) {
                if (paid == split && lots.take(split)) paid++;
                remainder = after;
                split++;
                return false;
            }
        }
        if (remainder == 0 && paid == split) return matched = true;
        long displacement = Math.abs(remainder / divisor);
        // Preserve both endpoints. Distant targets need a wider interval
        // even if this leaves room for only one outstanding exchange.
        if (remainder % divisor != 0 || displacement > range ||
                displacement > (bits / (base == 0 ? 1 : 3) - 1) / 2) return true;
        band = (int) Math.min(range, Math.max(width, displacement));
        if (base != 0) {
            radius = Math.min((bits / (2 * band + 1) - 1) / 2, Math.min(split, size - split));
            if (radius == 0) return true;
        }
        if (!lots.reserve(256L + band / 2 + 8L * radius)) return true;
        goal = band + (int) (remainder / divisor);
        balance = radius;
        mask = BigInteger.ONE.shiftLeft(2 * band + 1).subtract(BigInteger.ONE);
        live = new BigInteger[2 * radius + 1];
        Arrays.fill(live, BigInteger.ZERO);
        live[radius] = BigInteger.ONE.shiftLeft(band);
        return false;
    }

    private int position(int at) {
        if (at < 2 * Math.min(split, size - split))
            return (at & 1) == 0 ? split - 1 - at / 2 : split + at / 2;
        return split < size - split ? at : size - 1 - at;
    }

    private boolean extend() {
        int i = position(layers.size());
        // Untouched prefix lots stay funded. Unwind them in reverse as
        // they enter the window. A blocked prefix must enter it too.
        if (i < paid) lots.undo(--paid);
        int sign = i < split ? -1 : 1;
        int direction = radius == 0 ? 0 : sign;
        long delta = sign * ((lots.units(i) - base) / divisor);
        if (!lots.reserve(128L + live.length * (80L + band / 4))) return true;
        var layer = new Layer(live, i, direction, delta);
        layers.add(layer);
        if (Math.abs(delta) > 2L * band) return false;
        var next = live.clone();
        for (int j = 0; j < live.length; j++) {
            int before = j - direction;
            if (before < 0 || before >= live.length || live[before].signum() == 0) continue;
            budget.operations(SCAN, 0, 3 * (1 + band / 16));
            next[j] = next[j].or(live[before].shiftLeft((int) delta).and(mask));
        }
        int fixed = Math.max(0, Math.min(split - (layers.size() + 1) / 2, size - layers.size()));
        long predecessor = goal - delta;
        if (paid >= fixed && predecessor >= 0 && predecessor <= 2L * band &&
                live[balance - direction].testBit((int) predecessor)) {
            depth = layers.size() - 1;
            layer.choice = 1;
        }
        live = next;
        return false;
    }

    private boolean recover() {
        var layer = layers.get(depth);
        if (layer.choice == 2) {
            if (++depth == layers.size()) {
                depth = -1;
                return false;
            }
            var parent = layers.get(depth);
            boolean flipped = parent.choice == 2;
            if ((parent.index < split) != flipped) lots.undo(parent.index);
            if (flipped) {
                goal += (int) parent.delta;
                balance += parent.direction;
            }
            return false;
        }
        boolean flip = layer.choice++ == 1;
        if (flip) {
            int before = balance - layer.direction;
            long predecessor = goal - layer.delta;
            if (before < 0 || before >= live.length || predecessor < 0 || predecessor > 2L * band ||
                    !layer.before[before].testBit((int) predecessor)) return false;
        } else if (!layer.before[balance].testBit(goal)) return false;
        if ((layer.index < split) != flip && !lots.take(layer.index)) return false;
        if (flip) {
            goal -= (int) layer.delta;
            balance -= layer.direction;
        }
        if (depth == 0) return matched = true;
        layers.get(--depth).choice = 0;
        return false;
    }

    boolean matched() { return matched; }
}
