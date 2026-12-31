// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.TreeMap;

/**
 * Descending, one-use subset-sum shifts. A newly reached sum stores the
 * item that first reached it. Its index is bit-sliced across the word so
 * all 64 predecessors can be installed together. Pages exist only for
 * reached sums, including when the requested endpoint is near 2^31.
 */
final class CountSubsetSums implements AutoCloseable {
    private static final int WORDS = 64; // 512 bytes per plane, independent of the cap.
    private final PlanningBudget budget;
    private final TreeMap<Integer, long[]> pages = new TreeMap<>();
    private final int planes, floor, cap;
    private long memory;
    private int maximum, first, last = -1, selected = -1;
    private boolean refused;

    CountSubsetSums(int items, int floor, int cap, PlanningBudget budget) {
        this.budget = budget;
        this.cap = cap;
        this.floor = floor;
        planes = Integer.SIZE - Integer.numberOfLeadingZeros(Math.max(0, items - 1));
        if (floor == 0) selected = 0;
        else add(0, 1L, 0);
    }

    boolean refused() { return refused; }
    int selected() { return selected; }
    boolean shifted() { return last < first; }

    private long bits(int word) {
        var page = pages.get(word / WORDS);
        return page == null ? 0 : page[word % WORDS];
    }

    private void add(int word, long added, int item) {
        if (item != 0) budget.wordOperations(Integer.bitCount(item), 0);
        int key = word / WORDS;
        var page = pages.get(key);
        if (page == null) {
            int words = Math.min(WORDS, (cap >>> 6) - key * WORDS + 1);
            int entries = words * (planes + 1);
            long bytes = 128L + entries * 8L;
            if (!budget.tryReserveSpare(bytes)) {
                refused = true;
                return;
            }
            memory += bytes;
            try {
                page = new long[entries];
                pages.put(key, page);
            } catch (RuntimeException | Error failure) {
                memory -= bytes;
                budget.release(bytes);
                throw failure;
            }
        }
        int j = word % WORDS, stride = page.length / (planes + 1);
        page[j] |= added;
        for (int mask = item; mask != 0; mask &= mask - 1)
            page[j + stride * (Integer.numberOfTrailingZeros(mask) + 1)] |= added;
        long eligible = word < (floor >>> 6) ? 0 : word == (floor >>> 6) ? added & (-1L << (floor & 63)) : added;
        if (eligible != 0) selected = (word << 6) + Long.numberOfTrailingZeros(eligible);
    }

    // Advance at most one destination word. The owner keeps item and
    // weight unchanged until shifted(), selected() >= 0, or refused().
    int step(int item, int weight) {
        if (shifted()) {
            maximum = (int) Math.min(cap, maximum + (long) weight);
            last = maximum >>> 6;
            first = weight >>> 6;
        }
        int word = last--;
        int source = word - first, shift = weight & 63;
        long moved = bits(source) << shift;
        if (shift != 0 && source > 0) moved |= bits(source - 1) >>> (64 - shift);
        if (moved == 0) {
            // The highest possible carry from a populated page reaches
            // its successor's first word. Never skip this boundary.
            if (source > 0 && !pages.containsKey((source - 1) / WORDS)) {
                int previous = pages.lowerKey((source - 1) / WORDS);
                last = first + (previous + 1) * WORDS;
            }
            return 0;
        }
        if (word == (cap >>> 6)) moved &= -1L >>> (63 - (cap & 63));
        long added = moved & ~bits(word);
        if (added != 0) add(word, added, item);
        return Long.bitCount(added);
    }

    int predecessor(int sum) {
        int word = sum >>> 6, item = 0;
        var page = pages.get(word / WORDS);
        long bit = 1L << (sum & 63);
        if (page == null || (page[word % WORDS] & bit) == 0)
            throw new IllegalStateException("Missing subset-sum predecessor");
        int stride = page.length / (planes + 1);
        budget.wordOperations(planes, 0);
        for (int i = 0; i < planes; i++)
            if ((page[word % WORDS + (i + 1) * stride] & bit) != 0) item |= 1 << i;
        return item;
    }

    @Override public void close() {
        pages.clear();
        budget.release(memory);
        memory = 0;
    }
}
