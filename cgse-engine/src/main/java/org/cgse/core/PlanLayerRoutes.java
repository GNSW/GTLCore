// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import org.cgse.core.PlanGraphLayout.Point;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntUnaryOperator;

/** One lane allocator for branching cycles and the links between components. */
final class PlanLayerRoutes {
    private static final int COLUMN = 72, ROW = 56;
    private final Map<PlanTopology.Edge, Route> routes = new HashMap<>();
    private final double[] x, y;
    final double width, height, middle;

    record FixedColumns(Point[] slots, double[] left, double[] widths, double[] heights, double maxHeight) {}

    PlanLayerRoutes(List<PlanTopology.Edge> links, IntUnaryOperator local, int[] column,
                    List<List<Integer>> layers, FixedColumns fixed) {
        int size = column.length, columns = layers.size();
        List<List<Route>> incoming = lists(size), outgoing = lists(size);
        List<Route> detours = new ArrayList<>();
        int[] exitBias = new int[size], entryBias = new int[size];
        for (var edge : links) {
            int a = local.applyAsInt(edge.from()), b = local.applyAsInt(edge.to());
            var route = new Route(a, b, column[b] - column[a]);
            routes.put(edge, route);
            outgoing.get(a).add(route);
            if (a != b) incoming.get(b).add(route);
            if (route.span == 1) {
                exitBias[a]++;
                entryBias[b]++;
            } else if (a != b) detours.add(route);
        }

        y = new double[size];
        if (fixed != null) {
            // A layer may contain several pre-positioned rings. Keep each ring intact.
            for (int i = 0; i < size; i++) y[i] = fixed.slots[i].y();
            for (var layer : layers) layer.sort(Comparator.comparingDouble(v -> y[v]));
        } else {
            for (var layer : layers) {
                for (int i = 0; i < layer.size(); i++) y[layer.get(i)] = (i - (layer.size() - 1) * 0.5) * ROW;
            }
            // Order siblings by their neighbours and move short columns with their branch.
            double[] target = new double[size];
            for (int c = 1; c < columns; c++) align(layers.get(c), incoming, true, target, y);
            for (int c = columns - 2; c >= 0; c--) align(layers.get(c), outgoing, false, target, y);
        }

        // A track must clear every intervening slot and previously routed
        // horizontal span. Disjoint intervals can reuse the same track.
        var above = new Envelope(columns);
        var below = new Envelope(columns);
        for (var layer : layers) {
            countTurns(layer, exitBias);
            countTurns(layer, entryBias);
        }
        if (fixed == null) {
            for (int v = 0; v < size; v++) {
                boolean self = false;
                for (var r : outgoing.get(v)) if (r.self()) self = true;
                above.reserve(column[v], column[v], -y[v] + (self ? 36 : 26));
                below.reserve(column[v], column[v], y[v] + 26);
            }
        } else {
            for (int c = 0; c < columns; c++) {
                above.reserve(c, c, (fixed.heights[c] - fixed.maxHeight) / 2);
                below.reserve(c, c, (fixed.maxHeight + fixed.heights[c]) / 2);
            }
        }
        detours.sort(Comparator.comparingInt(r -> Math.abs(r.span)));
        List<List<Route>> left = lists(columns), right = lists(columns);
        for (var r : detours) {
            int a = column[r.from], b = column[r.to];
            int lo = Math.min(a, b), hi = Math.max(a, b);
            double top = -above.limit(lo, hi), bottom = below.limit(lo, hi);
            int start = 2 * a + 1, end = 2 * b;
            int upper = above.crossings(start) + above.crossings(end);
            int lower = below.crossings(start) + below.crossings(end);
            int difference = upper - lower + exitBias[r.from] + entryBias[r.to];
            if (difference < 0 || difference == 0 && y[r.from] + y[r.to] < top + bottom) {
                r.lane = top;
                above.reserve(lo, hi, -top + 8);
                above.span(start, end);
            } else {
                r.lane = bottom;
                below.reserve(lo, hi, bottom + 8);
                below.span(start, end);
            }
            right.get(a).add(r);
            left.get(b).add(r);
        }
        for (int v = 0; v < size; v++) {
            ports(outgoing.get(v), true, y, y[v]);
            ports(incoming.get(v), false, y, y[v]);
        }
        x = new double[columns];
        double end = 0;
        for (int c = 0; c < columns; c++) {
            double in = turns(left.get(c), false, y), out = turns(right.get(c), true, y);
            for (int v : layers.get(c)) {
                for (var r : incoming.get(v)) if (r.span == 1) r.left = in - 10;
                for (var r : outgoing.get(v)) if (r.span == 1) r.right = out - 10;
            }
            x[c] = end + in;
            end = x[c] + out;
        }
        width = end + 24;
        double top = -above.limit(0, columns - 1), bottom = below.limit(0, columns - 1);
        height = bottom - top + 32;
        middle = (top + bottom) / 2;
        if (fixed != null) {
            for (var r : routes.values()) {
                int a = column[r.from], b = column[r.to];
                r.right += fixed.left[a] + fixed.widths[a] - 28 - fixed.slots[r.from].x();
                r.left += fixed.slots[r.to].x() - fixed.left[b] - 28;
            }
        }
    }

    Point offset(int v, int column) {
        return new Point(x[column] + 12 - width / 2, y[v] - middle);
    }

    // Cost of turning up instead of down past other slots' direct connections.
    private static void countTurns(List<Integer> layer, int[] counts) {
        int total = 0, before = 0;
        for (int v : layer) total += counts[v];
        for (int v : layer) {
            int current = counts[v];
            counts[v] = before - (total - before - current);
            before += current;
        }
    }

    private static List<List<Route>> lists(int n) {
        List<List<Route>> lists = new ArrayList<>(n);
        for (int i = 0; i < n; i++) lists.add(new ArrayList<>());
        return lists;
    }

    private static final class Route {
        final int from, to, span;
        double lane, exit, entry, right, left;

        Route(int from, int to, int span) {
            this.from = from;
            this.to = to;
            this.span = span;
        }

        boolean self() { return from == to; }

        int side(double center) {
            if (self()) return -3;
            if (span == 1) return 0;
            int order = span > 0 ? 1 : 2;
            return lane < center ? -order : order;
        }
    }

    private static void align(List<Integer> layer, List<List<Route>> neighbours, boolean forward, double[] target, double[] y) {
        for (int v : layer) {
            double sum = 0;
            int weight = 0;
            for (var r : neighbours.get(v)) {
                if (r.span != 1) continue;
                sum += y[forward ? r.from : r.to];
                weight++;
            }
            target[v] = weight == 0 ? y[v] : sum / weight;
        }
        if (layer.size() == 1) {
            int v = layer.get(0);
            y[v] = target[v];
            return;
        }
        layer.sort(Comparator.comparingDouble(v -> target[v]));
        // Isotonic regression after subtracting row spacing. Pool only
        // colliding neighbours, so a free branch can follow its parent.
        int[] counts = new int[layer.size()];
        double[] means = new double[layer.size()];
        int blocks = 0;
        for (int i = 0; i < layer.size(); i++) {
            means[blocks] = target[layer.get(i)] - i * (double) ROW;
            counts[blocks++] = 1;
            while (blocks > 1 && means[blocks - 2] > means[blocks - 1]) {
                int b = --blocks;
                int n = counts[b - 1] + counts[b];
                means[b - 1] = (means[b - 1] * counts[b - 1] + means[b] * counts[b]) / n;
                counts[b - 1] = n;
            }
        }
        int i = 0;
        for (int b = 0; b < blocks; b++) {
            for (int k = 0; k < counts[b]; k++, i++) y[layer.get(i)] = Math.rint(means[b]) + i * (double) ROW;
        }
    }

    private static void ports(List<Route> edges, boolean outgoing, double[] y, double center) {
        // Back edges approach the turn from the opposite direction. Reverse
        // their port order so nested returns stay nested all the way to the slot.
        if (edges.size() < 2) return;
        edges.sort(Comparator.comparingInt((Route r) -> r.side(center)).thenComparingDouble(r ->
                r.span == 1 ? y[outgoing ? r.to : r.from] : r.span > 0 ? r.lane : -r.lane));
        int n = edges.size();
        double step = n < 2 ? 0 : Math.min(10, 16.0 / (n - 1));
        for (int i = 0; i < n; i++) {
            var r = edges.get(i);
            double offset = (i - (n - 1) * 0.5) * step;
            if (outgoing) r.exit = offset;
            else r.entry = offset;
        }
    }

    private static double turns(List<Route> edges, boolean outgoing, double[] y) {
        if (edges.isEmpty()) return COLUMN / 2.0;
        // From above, the upper port turns closest to the slot. From below
        // the lower port turns closest. Sorting by run length crosses ties.
        edges.sort(Comparator.comparingDouble(r -> {
            double origin = outgoing ? y[r.from] + r.exit : y[r.to] + r.entry;
            return r.lane < origin ? origin : -origin;
        }));
        double x = 28;
        for (var r : edges) {
            if (outgoing) r.right = x;
            else r.left = x;
            x += 4;
        }
        return x + 10;
    }

    /** Range maximum with range reservations, without expanding long links into one vertex per column. */
    private static final class Envelope {
        private final int size;
        private final double[] all, any;
        private final int[] turns;

        Envelope(int columns) {
            size = columns;
            all = new double[4 * columns];
            any = new double[4 * columns];
            turns = new int[2 * columns + 1];
            Arrays.fill(all, Double.NEGATIVE_INFINITY);
            Arrays.fill(any, Double.NEGATIVE_INFINITY);
        }

        // A new outer turn crosses the tracks that span its gutter. Count
        // open intervals using a difference array indexed by a Fenwick tree.
        void span(int start, int end) {
            int lo = Math.min(start, end), hi = Math.max(start, end);
            for (int i = lo + 2; i < turns.length; i += i & -i) turns[i]++;
            for (int i = hi + 1; i < turns.length; i += i & -i) turns[i]--;
        }

        int crossings(int gutter) {
            int total = 0;
            for (int i = gutter + 1; i > 0; i -= i & -i) total += turns[i];
            return total;
        }

        void reserve(int left, int right, double value) {
            reserve(1, 0, size - 1, left, right, value);
        }

        private void reserve(int i, int lo, int hi, int left, int right, double value) {
            any[i] = Math.max(any[i], value);
            if (left <= lo && hi <= right) {
                all[i] = Math.max(all[i], value);
                return;
            }
            int mid = (lo + hi) >>> 1;
            if (left <= mid) reserve(i * 2, lo, mid, left, right, value);
            if (right > mid) reserve(i * 2 + 1, mid + 1, hi, left, right, value);
        }

        double limit(int left, int right) {
            return limit(1, 0, size - 1, left, right);
        }

        private double limit(int i, int lo, int hi, int left, int right) {
            if (left <= lo && hi <= right) return any[i];
            int mid = (lo + hi) >>> 1;
            double best = all[i];
            if (left <= mid) best = Math.max(best, limit(i * 2, lo, mid, left, right));
            if (right > mid) best = Math.max(best, limit(i * 2 + 1, mid + 1, hi, left, right));
            return best;
        }
    }

    void route(List<Point> path, PlanTopology.Edge edge, Point from, Point to, double originY) {
        var r = routes.get(edge);
        if (r.self()) {
            path.add(new Point(from.x() + 13, from.y() - 8));
            path.add(new Point(from.x() + 25, from.y() - 8));
            path.add(new Point(from.x() + 25, from.y() - 26));
            path.add(new Point(from.x(), from.y() - 26));
            path.add(new Point(from.x(), from.y() - 13));
            return;
        }
        double start = from.y() + r.exit, end = to.y() + r.entry;
        path.add(new Point(from.x() + 13, start));
        if (r.span == 1) {
            path.add(new Point(from.x() + r.right, start));
            path.add(new Point(to.x() - r.left, end));
        } else {
            double lane = originY + r.lane;
            double a = from.x() + r.right, b = to.x() - r.left;
            path.add(new Point(a, start));
            path.add(new Point(a, lane));
            path.add(new Point(b, lane));
            path.add(new Point(b, end));
        }
        path.add(new Point(to.x() - (r.entry < -4 ? 14 : 13), end));
    }
}
