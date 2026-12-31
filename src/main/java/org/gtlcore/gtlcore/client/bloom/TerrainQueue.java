package org.gtlcore.gtlcore.client.bloom;

import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;

import java.util.List;
import java.util.function.Predicate;

/**
 * Render-thread work queue. A section belongs to exactly one FIFO, including while its
 * priority changes. Off-screen work rotates through the frustum incrementally, so moving
 * the camera never needs a full heap rebuild or a scan to find the oldest task.
 */
final class TerrainQueue<T extends TerrainQueue.Node> {

    private static final int HIDDEN = 4;
    private final List<ObjectLinkedOpenHashSet<T>> queues = List.of(
            new ObjectLinkedOpenHashSet<>(), new ObjectLinkedOpenHashSet<>(), new ObjectLinkedOpenHashSet<>(),
            new ObjectLinkedOpenHashSet<>(), new ObjectLinkedOpenHashSet<>());
    private long serial, turns;
    private int size;

    abstract static class Node {

        int bucket = -1;
        long order;

        abstract int priority();
    }

    void offer(T node, boolean visible) {
        int next = visible ? node.priority() : HIDDEN;
        if (node.bucket == next) return;
        remove(node);
        node.bucket = next;
        node.order = ++serial;
        queues.get(next).add(node);
        size++;
    }

    void remove(T node) {
        if (node.bucket < 0) return;
        queues.get(node.bucket).remove(node);
        node.bucket = -1;
        size--;
    }

    void reveal(Predicate<T> visible) {
        var hidden = queues.get(HIDDEN);
        int count = (hidden.size() + 7) / 8;
        for (int i = 0; i < count; i++) {
            T next = hidden.first();
            if (visible.test(next)) offer(next, true);
            else hidden.addAndMoveToLast(next);
        }
    }

    T poll() {
        boolean oldest = (++turns & 7) == 0;
        T node = null;
        for (int i = 0; i < HIDDEN; i++) {
            var queue = queues.get(i);
            if (queue.isEmpty()) continue;
            if (node == null || queue.first().order < node.order) node = queue.first();
            if (!oldest) break;
        }
        if (node == null && size != 0) node = queues.get(HIDDEN).first();
        if (node != null) remove(node);
        return node;
    }

    boolean hasVisible() {
        return size != queues.get(HIDDEN).size();
    }

    boolean isEmpty() {
        return size == 0;
    }

    int size() {
        return size;
    }

    void clear() {
        for (var queue : queues) {
            for (T node : queue) node.bucket = -1;
            queue.clear();
        }
        size = 0;
    }
}
