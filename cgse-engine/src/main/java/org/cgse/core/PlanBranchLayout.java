// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import org.cgse.core.PlanGraphLayout.Box;
import org.cgse.core.PlanGraphLayout.Point;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Local coordinates for the paths between forks and joins inside one cyclic component. */
final class PlanBranchLayout {

    private static final int COLUMN = 72, ROW = 56;
    private final Point[] offsets;
    private final double width, height;
    private Box bounds;

    static PlanBranchLayout[] prepare(PlanTopology<?> topology) {
        int groups = topology.groups().size();
        PlanBranchLayout[] result = new PlanBranchLayout[groups];
        int[] internal = new int[groups];
        for (var edge : topology.edges()) {
            int group = topology.groupOf(edge.from());
            if (group == topology.groupOf(edge.to())) internal[group]++;
        }
        // In a nontrivial SCC one internal edge per vertex is a simple ring.
        // Collect edge lists only where a branch or a direct self-loop exists.
        List<List<PlanTopology.Edge>> edges = new ArrayList<>(groups);
        int[] local = null;
        for (var group : topology.groups()) {
            var nodes = group.nodes();
            if (group.cyclic() && (nodes.size() == 1 || internal[group.id()] > nodes.size())) {
                if (local == null) local = new int[topology.nodes().size()];
                for (int i = 0; i < nodes.size(); i++) local[nodes.get(i)] = i;
                edges.add(new ArrayList<>(internal[group.id()]));
            } else edges.add(null);
        }
        if (local == null) return result;
        for (var edge : topology.edges()) {
            int group = topology.groupOf(edge.from());
            if (edges.get(group) != null && group == topology.groupOf(edge.to())) edges.get(group).add(edge);
        }
        for (var group : topology.groups()) {
            var links = edges.get(group.id());
            if (links != null) result[group.id()] = new PlanBranchLayout(group.nodes().size(), links, local);
        }
        return result;
    }

    private PlanBranchLayout(int size, List<PlanTopology.Edge> links, int[] local) {
        int[] degree = new int[size];
        for (var edge : links) if (edge.from() != edge.to()) degree[local[edge.from()]]++;
        int root = 0;
        int[][] next = new int[size][];
        for (int i = 0; i < size; i++) {
            next[i] = new int[degree[i]];
            if (degree[i] > degree[root]) root = i;
        }
        for (var edge : links) {
            if (edge.from() == edge.to()) continue;
            int source = local[edge.from()];
            next[source][--degree[source]] = local[edge.to()];
        }
        // Reverse postorder keeps each fork's paths consecutive. Edges going
        // back in this order are drawn around the paths, never removed.
        int[] order = reversePostorder(root, next);
        int[] index = new int[size], column = new int[size];
        for (int i = 0; i < size; i++) index[order[i]] = i;
        for (int v : order) for (int w : next[v]) {
            if (index[v] < index[w]) column[w] = Math.max(column[w], column[v] + 1);
        }
        int columns = Arrays.stream(column).max().orElse(0) + 1;
        int[] counts = new int[columns], cursor = new int[columns];
        int rows = 0;
        for (int c : column) rows = Math.max(rows, ++counts[c]);
        width = (columns - 1) * (double) COLUMN + 96;
        height = (rows - 1) * (double) ROW + 104;
        offsets = new Point[size];
        for (int v : order) {
            int c = column[v];
            double y = (cursor[c]++ - (counts[c] - 1) * 0.5) * ROW;
            offsets[v] = new Point((c - (columns - 1) * 0.5) * COLUMN, y);
        }
    }

    private static int[] reversePostorder(int root, int[][] next) {
        int[] order = new int[next.length], stack = new int[next.length], cursor = new int[next.length];
        boolean[] visited = new boolean[next.length];
        int top = 0, left = order.length;
        stack[0] = root;
        visited[root] = true;
        while (top >= 0) {
            int v = stack[top];
            if (cursor[v] == next[v].length) {
                order[--left] = v;
                top--;
            } else {
                int w = next[v][cursor[v]++];
                if (!visited[w]) {
                    visited[w] = true;
                    stack[++top] = w;
                }
            }
        }
        if (left != 0) throw new IllegalArgumentException("Disconnected cyclic component");
        return order;
    }

    double width() { return width; }

    double height() { return height; }

    Box place(List<Integer> nodes, Point[] positions, double cx, double cy) {
        for (int i = 0; i < nodes.size(); i++) {
            Point p = offsets[i];
            positions[nodes.get(i)] = new Point(cx + p.x(), cy + p.y());
        }
        bounds = new Box(cx - width / 2, cy - height / 2, width, height);
        return bounds;
    }

    void route(List<Point> path, Point from, Point to) {
        path.add(from);
        double dx = to.x() - from.x(), dy = to.y() - from.y();
        if (from.equals(to)) {
            path.add(new Point(from.x() + 28, from.y() - 8));
            path.add(new Point(from.x() + 28, from.y() - 26));
            path.add(new Point(from.x(), from.y() - 26));
        } else if (dx > 0 && dx < COLUMN * 1.5) {
            // In a tall fan, leave each column before crossing another slot.
            boolean steep = Math.abs(dy) > 2 * ROW;
            double bend = Math.copySign(12, dy);
            if (steep) path.add(new Point(from.x() + 20, from.y() + bend));
            path.add(new Point((from.x() + to.x()) / 2, (from.y() + to.y()) / 2));
            if (steep) path.add(new Point(to.x() - 20, to.y() - bend));
        } else {
            // Keep vertical turns in the gutters. A shortcut across columns
            // passes between node rows, while feedback travels on the outside.
            double middle = (from.y() + to.y()) / 2;
            double center = bounds.y() + height / 2;
            double lane = to.x() <= from.x() ?
                    (middle < center ? bounds.y() + 12 : bounds.y() + height - 12) :
                    center + (Math.floor((middle - center) / (ROW / 2)) + 0.5) * (ROW / 2);
            double right = from.x() + 28, left = to.x() - 28;
            path.add(new Point(right, from.y()));
            path.add(new Point(right, lane));
            path.add(new Point((right + left) / 2, lane));
            path.add(new Point(left, lane));
            path.add(new Point(left, to.y()));
        }
        path.add(to);
    }
}
