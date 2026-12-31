package org.gtlcore.gtlcore.client.terminal;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;

/** Slots follow the chosen corner. Store resource IDs, with empty entries for deliberate gaps. */
final class TerminalAppLayout {

    private final List<String> slots = new ArrayList<>();
    final int size, pitch, width, height, columns, capacity;
    private final boolean right, bottom;

    TerminalAppLayout(List<String> ids, String saved, int size, boolean right, boolean bottom) {
        this.size = size;
        this.right = right;
        this.bottom = bottom;
        pitch = Math.min(88, Math.max(56, size + 22));
        width = Math.min(pitch, Math.max(48, size + 14));
        height = size + 17;
        columns = 264 / pitch;
        capacity = columns * (166 / (height + 2));
        int limit = ((ids.size() + capacity - 1) / capacity) * capacity;
        var remaining = new LinkedHashSet<>(ids);
        // When zooming in, close only the gaps that would create extra pages.
        for (String id : saved.split(",", -1)) {
            if (remaining.remove(id)) slots.add(id);
            else if (slots.size() + remaining.size() < limit) slots.add("");
        }
        for (String id : remaining) {
            int gap = slots.indexOf("");
            if (gap < 0) slots.add(id);
            else slots.set(gap, id);
        }
        while (slots.size() < limit) slots.add("");
    }

    int pages() {
        return slots.size() / capacity;
    }

    String id(int index) {
        return slots.get(index);
    }

    String swap(int from, int to) {
        Collections.swap(slots, from, to);
        return String.join(",", slots);
    }

    int left(int index) {
        int inset = index % columns * pitch + (pitch - width) / 2;
        return right ? 464 - inset - width : 200 + inset;
    }

    int top(int index) {
        int row = index % capacity / columns * (height + 2);
        return bottom ? 222 - height - row : 58 + row;
    }
}
