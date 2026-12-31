// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

/**
 * An indexed coordinate is a sum of a subset of one row, with arbitrary
 * signs. Bound its magnitude by the row 1-norm including transferred
 * columns. Prices, residuals, comparisons and box arithmetic stay long.
 */
final class CountPackingValues {
    enum Width {
        SHORT(Short.BYTES), INT(Integer.BYTES), LONG(Long.BYTES);

        final int bytes;
        Width(int bytes) { this.bytes = bytes; }
    }

    final Width width;
    private final short[] small;
    private final int[] compact;
    private final long[] wide;

    static Width width(long[][] rows, int from, int to, PlanningBudget budget) {
        Width result = Width.SHORT;
        for (long[] row : rows) {
            if (row.length < to) throw new IllegalArgumentException("Packing row width");
            long sum = 0;
            for (int i = from; i < to; i++) {
                budget.operation(PlanningBudget.Operation.INTEGER, 64);
                long value = row[i];
                if (value < -Integer.MAX_VALUE || value > Integer.MAX_VALUE) return Width.LONG;
                sum += Math.abs(value);
                if (sum > Integer.MAX_VALUE) return Width.LONG;
            }
            if (sum > Short.MAX_VALUE) result = Width.INT;
        }
        return result;
    }

    CountPackingValues(int length, Width width) {
        this.width = width;
        small = width == Width.SHORT ? new short[length] : null;
        compact = width == Width.INT ? new int[length] : null;
        wide = width == Width.LONG ? new long[length] : null;
    }

    int length() { return small != null ? small.length : compact != null ? compact.length : wide.length; }

    long get(int index) {
        if (small != null) return small[index];
        return compact != null ? compact[index] : wide[index];
    }

    void set(int index, long value) {
        if (small != null) {
            if ((short) value != value) throw new ArithmeticException("Packing coordinate overflow");
            small[index] = (short) value;
        } else if (compact != null) compact[index] = Math.toIntExact(value);
        else wide[index] = value;
    }

    void copy(int index, long[] destination, int offset, int length) {
        if (wide != null) System.arraycopy(wide, index, destination, offset, length);
        else for (int i = 0; i < length; i++) destination[offset + i] = get(index + i);
    }

    void put(long[] source, int offset, int index, int length) {
        if (wide != null) System.arraycopy(source, offset, wide, index, length);
        else for (int i = 0; i < length; i++) set(index + i, source[offset + i]);
    }
}
