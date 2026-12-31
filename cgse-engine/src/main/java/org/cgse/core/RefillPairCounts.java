// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.Function;

/**
 * Two-source covers inside backward expansion. Single-output, same-input pairs
 * admit exact residue counts; other pairs use positive-only corner hints. A
 * declined pair or unsuccessful finite hint search proves no full-model fact.
 */
final class RefillPairCounts<K> extends RefillCover<K> {
    record Choice<K>(K key, GraphRecipe<K> first, GraphRecipe<K> second) {}
    private record Row(BigInteger a, BigInteger b, BigInteger need) {}
    private final Choice<K> choice;
    private final Function<K, BigInteger> deficit;
    private final PlanningBudget budget;
    private List<Row> rows = new ArrayList<>();
    private Set<Row> planes = new HashSet<>();
    private Iterator<K> keys;
    private boolean second, done;
    private int i, j = 1, rounding, checking = -1;
    private BigInteger x, y, cornerX, cornerY, bestX, bestY, bestSize;
    private SummaryComputation<K> computation;
    private PlanStep word;
    private RefillBatchCounts<K> batches;
    private boolean exactSameInput;
    private long memory, planeBytes;
    private int liveRows, extraWords;

    RefillPairCounts(Choice<K> choice, Function<K, BigInteger> deficit, PlanningBudget budget) {
        this.choice = choice; this.deficit = deficit; this.budget = budget;
        var a = choice.first(); var b = choice.second();
        if (a.id().equals(b.id()) || a.batchSensitiveInputs() || b.batchSensitiveInputs() ||
                !reserve(1024)) { done = true; return; }
        keys = a.outputs().keySet().iterator();
    }

    static <K> RefillPairCounts<K> sameInput(Choice<K> choice, BigInteger need, PlanningBudget budget) {
        var result = new RefillPairCounts<>(choice, key -> BigInteger.ZERO, budget);
        result.exactSameInput = true;
        if (!result.done && result.widen(need)) result.batches = new RefillBatchCounts<>(choice, need, budget);
        return result;
    }

    boolean exactSameInput() { return exactSameInput; }

    boolean step() {
        budget.checkpoint();
        if (done) return true;
        if (computation != null) {
            if (!computation.step()) return false;
            done = true; return true;
        }
        if (batches != null) {
            if (!batches.step()) return false;
            bestX = batches.firstCount(); bestY = batches.secondCount(); batches = null;
            if (bestX == null) { done = true; return true; }
            beginSummary(); return false;
        }
        do {
            budget.check();
            if (keys != null) {
                if (!keys.hasNext()) {
                    if (!second) { second = true; keys = choice.second().outputs().keySet().iterator(); continue; }
                    keys = null;
                    if (liveRows < 2) { done = true; return true; }
                    // Interior mixtures only. Whole-source alternatives already
                    // received their original service before this continuation.
                    rows.add(new Row(BigInteger.ONE, BigInteger.ZERO, BigInteger.ONE));
                    rows.add(new Row(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE));
                    continue;
                }
                K key = keys.next();
                if (second && choice.first().outputs().containsKey(key)) continue;
                BigInteger a = gain(choice.first(), key), b = gain(choice.second(), key);
                // Cross-consumption requires another candidate representation;
                // a signed row cannot use this monotone corner rounding.
                if (a.signum() < 0 || b.signum() < 0) { done = true; return true; }
                BigInteger need = deficit.apply(key);
                if (a.signum() == 0 && b.signum() == 0 || need.signum() <= 0) continue;
                liveRows++;
                // Several products can impose the very same plane. Only
                // distinct intersections need rounding; the physical fold
                // still visits every port, including the merged products.
                var row = new Row(a, b, need);
                if (planes.contains(row)) continue;
                long bytes = 320L + ((need.bitLength() + 7L) >>> 3);
                if (!widen(need) || !reserve(bytes)) return true;
                planeBytes += bytes;
                planes.add(row);
                rows.add(row);
            } else if (checking >= 0) {
                if (checking == rows.size()) {
                    var size = x.add(y);
                    // Firing count ranks hints only; terminal supply vectors
                    // determine publication and are never replaced by this sum.
                    if (bestSize == null || size.compareTo(bestSize) < 0) {
                        bestX = x; bestY = y; bestSize = size;
                    }
                    checking = -1; continue;
                }
                if (extraWords != 0) budget.charge(extraWords);
                var row = rows.get(checking++);
                if (row.a.multiply(x).add(row.b.multiply(y)).compareTo(row.need) < 0) checking = -1;
            } else if (cornerX != null) {
                if (rounding == 4) { cornerX = cornerY = null; continue; }
                x = cornerX.add((rounding & 1) == 0 ? BigInteger.ZERO : BigInteger.ONE);
                y = cornerY.add((rounding & 2) == 0 ? BigInteger.ZERO : BigInteger.ONE);
                rounding++;
                if (x.signum() > 0 && y.signum() > 0) checking = 0;
            } else {
                if (j == rows.size()) { i++; j = i + 1; }
                if (j >= rows.size()) {
                    if (bestSize == null) { done = true; return true; }
                    beginSummary();
                    return false;
                }
                var a = rows.get(i); var b = rows.get(j++);
                BigInteger determinant = a.a.multiply(b.b).subtract(b.a.multiply(a.b));
                if (determinant.signum() == 0) continue;
                if (extraWords != 0) budget.charge(2L * extraWords);
                BigInteger nx = a.need.multiply(b.b).subtract(b.need.multiply(a.b));
                BigInteger ny = a.a.multiply(b.need).subtract(b.a.multiply(a.need));
                if (determinant.signum() < 0) { determinant = determinant.negate(); nx = nx.negate(); ny = ny.negate(); }
                if (nx.signum() < 0 || ny.signum() < 0) continue;
                cornerX = nx.divide(determinant); cornerY = ny.divide(determinant); rounding = 0;
            }
        } while (budget.continueTurn());
        return false;
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserveSpare(bytes)) { done = true; return false; }
        memory += bytes;
        return true;
    }

    // Counts, incumbent, intersection numerators and rounding scratch
    // grow with the widest active row. Gains are bounded by one long.
    private boolean widen(BigInteger need) {
        int words = Math.max(0, need.bitLength() - 1) >>> 6;
        if (words <= extraWords) return true;
        if (!reserve(16L * Long.BYTES * (words - extraWords))) return false;
        extraWords = words;
        return true;
    }

    private void beginSummary() {
        planes = null;
        rows = null;
        memory -= planeBytes;
        budget.release(planeBytes);
        // Only a successful pair needs a word and the two batch folds.
        var a = choice.first(); var b = choice.second();
        long ports = (long) a.inputs().size() + a.outputs().size() + b.inputs().size() + b.outputs().size();
        long perPort = 640L + 6L * Long.BYTES * extraWords;
        if (ports > (Long.MAX_VALUE - 2048) / perPort || !reserve(2048 + ports * perPort)) {
            done = true;
            return;
        }
        var steps = new ArrayList<PlanStep>(2);
        if (bestX.signum() > 0) steps.add(PlanStep.batch(choice.first().id(), bestX));
        if (bestY.signum() > 0) steps.add(PlanStep.batch(choice.second().id(), bestY));
        word = new PlanStep.Sequence(steps);
        computation = SummaryComputation.borrowed(word,
                Map.of(choice.first().id(), choice.first(), choice.second().id(), choice.second()), budget);
    }

    private static <K> BigInteger gain(GraphRecipe<K> recipe, K key) {
        return BigInteger.valueOf(recipe.outputs().getOrDefault(key, 0L)).subtract(BigInteger.valueOf(recipe.inputs().getOrDefault(key, 0L)));
    }
    Choice<K> choice() { return choice; }
    List<GraphRecipe<K>> bindings() { return List.of(choice.first(), choice.second()); }
    PlanStep word() { return word; }
    BigInteger firstCount() { return bestX; }
    SequenceSummary<K> summary() { return computation == null || !done ? null : computation.result(); }
    @Override public void close() {
        if (computation != null) { computation.close(); computation = null; }
        budget.release(memory); memory = 0;
    }
}
