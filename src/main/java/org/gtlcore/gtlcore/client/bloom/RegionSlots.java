package org.gtlcore.gtlcore.client.bloom;

import java.util.TreeMap;

/** Stable section allocations. Freed gaps coalesce; live sections never move. */
final class RegionSlots {

    private final TreeMap<Integer, Integer> free = new TreeMap<>();
    private final int limit;
    private int used;

    RegionSlots(int limit) {
        this.limit = limit;
    }

    int allocate(int bytes) {
        if (bytes <= 0 || bytes % 128 != 0) throw new IllegalArgumentException("Complete quads required");
        for (var gap : free.entrySet()) {
            if (gap.getValue() < bytes) continue;
            int offset = gap.getKey(), length = gap.getValue();
            free.remove(offset);
            if (length > bytes) free.put(offset + bytes, length - bytes);
            return offset;
        }
        if ((long) used + bytes > limit) return -1;
        int offset = used;
        used += bytes;
        return offset;
    }

    boolean grow(int offset, int from, int to) {
        if (from <= 0 || to < from || to % 128 != 0) throw new IllegalArgumentException("Invalid slot growth");
        if (from == to) return true;
        int end = offset + from;
        int extra = to - from;
        if (end == used) {
            if (extra > limit - used) return false;
            used += extra;
            return true;
        }
        Integer gap = free.get(end);
        if (gap == null || gap < extra) return false;
        free.remove(end);
        if (gap > extra) free.put(end + extra, gap - extra);
        return true;
    }

    void release(int offset, int bytes) {
        var before = free.lowerEntry(offset);
        if (before != null && before.getKey() + before.getValue() == offset) {
            offset = before.getKey();
            bytes += before.getValue();
            free.remove(before.getKey());
        }
        Integer after = free.remove(offset + bytes);
        if (after != null) bytes += after;
        if (offset + bytes == used) used = offset;
        else free.put(offset, bytes);
    }

    int used() {
        return used;
    }
}
