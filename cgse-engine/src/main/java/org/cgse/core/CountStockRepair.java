// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;

import static java.math.BigInteger.ONE;

/**
 * Try to lift a zero-purchase relaxation to integral firing counts. Start
 * with the floor in original coordinates. A deficit requests whole lots
 * from the largest contributor. At a terminal input, undo a consumer
 * instead, preferring one split by the relaxation. Neither choice is a cut.
 *
 * The caller charges each step, checks all original rows afterwards and
 * still has to recover a runnable order. Each repair touches only columns
 * in the original request, using the recipes as the reverse incidence.
 */
final class CountStockRepair<K> {
    private final Map<K, BalancedFlow.Material<K>> materials;
    private final IntFunction<GraphRecipe<K>> recipe;
    private final IntPredicate fractional;
    private final IntConsumer wide;
    private final BigInteger[] point, residual;
    private final int[] supplier;
    private final ArrayDeque<BalancedFlow.Material<K>> pending = new ArrayDeque<>();
    private final BitSet queued = new BitSet(), visited = new BitSet(), withdrawn = new BitSet();
    private long remaining;
    private BalancedFlow.Material<K> row;
    private Iterator<Map.Entry<Integer, BigInteger>> terms;
    private int selected;
    private boolean split;
    private BigInteger mass, delta;
    private GraphRecipe<K> moving;
    private Iterator<K> keys;
    private final BitSet applied = new BitSet();
    private boolean outputs, revisit;
    boolean done, repaired;

    static long bytes(int rows, int columns) {
        return 1024L + 128L * rows + (columns + 7L) / 2L;
    }

    CountStockRepair(Map<K, BalancedFlow.Material<K>> materials, int size, BigInteger[] point,
                     IntFunction<GraphRecipe<K>> recipe, IntPredicate fractional, IntConsumer wide) {
        this.materials = materials;
        this.point = point;
        this.recipe = recipe;
        this.fractional = fractional;
        this.wide = wide;
        residual = new BigInteger[size];
        supplier = new int[size];
    }

    void seed(BalancedFlow.Material<K> m, BigInteger value) {
        remaining += m.terms.size();
        update(m, value);
    }

    private void update(BalancedFlow.Material<K> m, BigInteger value) {
        if (value.bitLength() > 128) wide.accept(value.bitLength());
        residual[m.index] = value;
        if (value.signum() < 0 && !queued.get(m.index)) {
            queued.set(m.index);
            pending.add(m);
        }
    }

    void step() {
        if (moving != null) {
            if (keys.hasNext()) adjust(keys.next());
            else if (outputs) moving = null;
            else {
                outputs = true;
                keys = moving.outputs().keySet().iterator();
            }
        } else if (row == null) {
            var m = pending.poll();
            if (m == null) { repaired = done = true; return; }
            queued.clear(m.index);
            if (residual[m.index].signum() >= 0) return;
            row = m;
            selected = supplier[m.index] - 1;
            if (selected >= 0 && !withdrawn.get(selected)) terms = null;
            else {
                // Retry a list only to replace a withdrawn supplier or
                // release another terminal. Charge those scans alongside
                // repeated increases, one extra incidence pass in total.
                if (visited.get(m.index)) {
                    remaining -= m.terms.size();
                    if (remaining < 0) { done = true; return; }
                }
                visited.set(m.index);
                selected = -1;
                terms = row.terms.entrySet().iterator();
            }
        } else if (terms != null && terms.hasNext()) {
            var t = terms.next();
            consider(t.getKey(), t.getValue());
        } else if (selected < 0) done = true;
        else {
            var lot = row.terms.get(selected).abs();
            delta = residual[row.index].negate().subtract(ONE).divide(lot).add(ONE);
            if (row.raw) {
                delta = delta.negate();
                withdrawn.set(selected);
            } else supplier[row.index] = selected + 1;
            point[selected] = point[selected].add(delta);
            if (point[selected].bitLength() > 128) wide.accept(point[selected].bitLength());
            // One withdrawal per supplier, and one initial application.
            // Repeated increases share the rescan allowance with retries.
            revisit = !row.raw && applied.get(selected);
            applied.set(selected);
            moving = recipe.apply(selected);
            outputs = false;
            keys = moving.inputs().keySet().iterator();
            row = null;
        }
    }

    private void consider(int j, BigInteger a) {
        if (a.signum() != (row.raw ? -1 : 1) || withdrawn.get(j)) return;
        var score = point[j].multiply(a.abs());
        if (row.raw && score.compareTo(residual[row.index].negate()) < 0) return;
        boolean f = row.raw && fractional.test(j);
        if (selected >= 0 && (f != split ? !f : score.compareTo(mass) <= 0)) return;
        mass = score;
        selected = j;
        split = f;
    }

    private void adjust(K key) {
        // The row already includes both the debit and its refund.
        if (outputs && moving.inputs().containsKey(key)) return;
        var m = materials.get(key);
        if (m == null || m.index < 0) return;
        if (revisit && --remaining < 0) { done = true; return; }
        var coefficient = m.terms.get(selected);
        if (coefficient != null && coefficient.signum() != 0)
            update(m, CountBounds.addProduct(residual[m.index], coefficient, delta));
    }
}
