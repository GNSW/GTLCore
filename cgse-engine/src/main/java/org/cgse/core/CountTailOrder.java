// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.Iterator;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;

/**
 * Order the acyclic ends of an integer balance update. For a row with one
 * producer p, each other column v can change the demand on p. Count v -> p
 * as an unresolved dependency of v. A shared row pins all its columns.
 *
 * Peel sinks, including every output row of a producer. The peeled columns
 * cannot affect the remaining core. In reverse order all consumers of a
 * peeled producer are final before it runs, even with multiple co-products.
 * This only orders proposals. It implies no bound on a different solution.
 */
final class CountTailOrder {
    static final int TERMINAL = -1;
    static final int SHARED = -2;

    private final IntUnaryOperator supplier;
    private final IntFunction<Set<Integer>> columns;
    private final int[] uses, head, next, order;
    private int row, scan, first, end, producer, link, cursor;
    private Iterator<Integer> terms;
    private boolean complete;

    static long bytes(int variables, int rows) { return 384L + 12L * variables + 4L * rows; }

    CountTailOrder(int variables, int rows, IntUnaryOperator supplier, IntFunction<Set<Integer>> columns) {
        this.supplier = supplier;
        this.columns = columns;
        uses = new int[variables];
        head = new int[variables];
        order = new int[variables];
        next = new int[rows];
    }

    // One charged step per term, row or column. Row links are one-based.
    boolean preparing() {
        if (complete) return false;
        if (terms != null) {
            if (terms.hasNext()) {
                int v = terms.next();
                if (v != producer) {
                    if (scan == 0) uses[v]++;
                    else if (--uses[v] == 0) order[end++] = v;
                }
            } else terms = null;
        } else if (row < next.length) {
            producer = supplier.applyAsInt(row);
            if (producer >= 0) {
                next[row] = head[producer];
                head[producer] = row + 1;
            }
            if (producer != TERMINAL) terms = columns.apply(row).iterator();
            row++;
        } else if (scan < head.length) {
            if (uses[scan] == 0) order[end++] = scan;
            scan++;
        } else if (link != 0) {
            terms = columns.apply(link - 1).iterator();
            link = next[link - 1];
        } else if (first < end) {
            producer = order[first++];
            link = head[producer];
        } else {
            complete = true;
            rewind();
        }
        return true;
    }

    boolean deferred(int v) { return v >= 0 && uses[v] == 0; }

    void rewind() { cursor = end; link = 0; }
    boolean pending() { return cursor > 0 || link != 0; }
    int nextColumn() { return order[--cursor]; }

    // An empty column also consumes a step, so a sparse tail can yield.
    int nextRow() {
        if (link == 0) link = head[nextColumn()];
        int r = link - 1;
        if (r >= 0) link = next[r];
        return r;
    }
}
