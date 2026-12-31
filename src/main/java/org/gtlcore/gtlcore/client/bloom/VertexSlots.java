package org.gtlcore.gtlcore.client.bloom;

/** Stable, quad-aligned GPU slots. Only allocate offset/length pages for occupied block rows. */
final class VertexSlots {

    private long[][] pages;
    private int used;

    int reserve(int index, int bytes) {
        if (bytes <= 0 || bytes % 128 != 0) throw new IllegalArgumentException("Complete quads required");
        if (pages == null) pages = new long[64][];
        int row = index >>> 6;
        long[] page = pages[row];
        if (page == null) pages[row] = page = new long[64];
        long slot = page[index & 63];
        if ((int) slot >= bytes) return (int) (slot >>> 32);
        int offset = used;
        used = Math.addExact(used, bytes);
        page[index & 63] = ((long) offset << 32) | bytes;
        return offset;
    }

    int offset(int index) {
        if (pages == null || pages[index >>> 6] == null) return -1;
        long slot = pages[index >>> 6][index & 63];
        return slot == 0 ? -1 : (int) (slot >>> 32);
    }

    int used() {
        return used;
    }
}
