// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.*;
import java.util.function.IntPredicate;

/** Immutable display geometry. Lay out the condensation DAG, then each component's loops and branches. */
public final class PlanGraphLayout<K> {

    public record Point(double x, double y) {}

    public record Box(double x, double y, double width, double height) {

        public boolean intersects(Box other) {
            return x <= other.x + other.width && x + width >= other.x &&
                    y <= other.y + other.height && y + height >= other.y;
        }

        public Box union(Box other) {
            double left = Math.min(x, other.x), top = Math.min(y, other.y);
            return new Box(left, top, Math.max(x + width, other.x + other.width) - left,
                    Math.max(y + height, other.y + other.height) - top);
        }
    }

    public record Link(PlanTopology.Edge edge, List<Point> path, boolean cyclic, Box bounds) {}

    public record Ring(int group, Box bounds) {}

    private final List<Point> points;
    private final List<Link> links;
    private final List<Ring> rings;
    private final Box bounds;
    private final Index nodeIndex, linkIndex, ringIndex;

    public PlanGraphLayout(PlanTopology<K> topology) {
        int count = topology.groups().size();
        int[] indegree = new int[count], rank = new int[count];
        List<Set<Integer>> outgoing = new ArrayList<>();
        for (int i = 0; i < count; i++) outgoing.add(new LinkedHashSet<>());
        for (var edge : topology.edges()) {
            int from = topology.groupOf(edge.from()), to = topology.groupOf(edge.to());
            if (from != to && outgoing.get(from).add(to)) indegree[to]++;
        }
        Deque<Integer> ready = new ArrayDeque<>();
        for (int i = 0; i < count; i++) if (indegree[i] == 0) ready.add(i);
        int maxRank = 0;
        while (!ready.isEmpty()) {
            int from = ready.removeFirst();
            for (int to : outgoing.get(from)) {
                rank[to] = Math.max(rank[to], rank[from] + 1);
                maxRank = Math.max(maxRank, rank[to]);
                if (--indegree[to] == 0) ready.addLast(to);
            }
        }
        PlanBranchLayout[] branches = PlanBranchLayout.prepare(topology);
        double[] widths = new double[maxRank + 1], heights = new double[maxRank + 1];
        double[] radii = new double[count];
        for (var group : topology.groups()) {
            double radius = group.cyclic() ? Math.max(46, group.nodes().size() * 34.0 / (2 * Math.PI)) : 0;
            radii[group.id()] = radius;
            var branch = branches[group.id()];
            int column = rank[group.id()];
            widths[column] = Math.max(widths[column], branch == null ? radius * 2 + 56 : branch.width() + 12);
            heights[column] += branch == null ? radius * 2 + 64 : branch.height() + 20;
        }
        List<PlanTopology.Edge> external = new ArrayList<>();
        double[] extra = new double[maxRank + 1];
        int[] clearance = new int[count];
        int[] track = new int[topology.nodes().size()];
        for (var edge : topology.edges()) {
            int from = topology.groupOf(edge.from()), to = topology.groupOf(edge.to());
            int a = rank[from], b = rank[to];
            if (a == b) continue;
            external.add(edge);
            if (radii[from] > 0) {
                clearance[from] += 4;
                track[edge.from()] += 4;
            }
            if (radii[to] > 0) {
                clearance[to] += 4;
                track[edge.to()] += 4;
            }
            if (b > a + 1) {
                extra[a] += 4;
                extra[b - 1] += 4;
            }
        }
        for (int i = 0; i < count; i++) heights[rank[i]] += 2 * clearance[i];
        double maxHeight = Arrays.stream(heights).max().orElse(0);
        double[] columnX = new double[widths.length], cursorY = new double[widths.length];
        for (int i = 0; i < widths.length; i++) {
            columnX[i] = i == 0 ? 0 : columnX[i - 1] + widths[i - 1] + 44 + extra[i - 1];
            cursorY[i] = (maxHeight - heights[i]) / 2;
        }
        Point[] positions = new Point[topology.nodes().size()];
        List<Ring> loops = new ArrayList<>();
        Box[] frames = new Box[count];
        for (var group : topology.groups()) {
            int column = rank[group.id()];
            double radius = radii[group.id()], cx = columnX[column] + widths[column] / 2;
            var branch = branches[group.id()];
            cursorY[column] += clearance[group.id()];
            if (branch != null) {
                double cy = cursorY[column] + branch.height() / 2 + 10;
                frames[group.id()] = branch.place(group.nodes(), positions, cx, cy);
                loops.add(new Ring(group.id(), frames[group.id()]));
                cursorY[column] += branch.height() + 20 + clearance[group.id()];
                continue;
            }
            double cy = cursorY[column] + radius + 32;
            cursorY[column] += radius * 2 + 64 + clearance[group.id()];
            // Resource and recipe vertices remain distinct even for self-replication.
            for (int i = 0; i < group.nodes().size(); i++) {
                double angle = Math.PI + 2 * Math.PI * i / group.nodes().size();
                positions[group.nodes().get(i)] = new Point(cx + radius * Math.cos(angle), cy + radius * Math.sin(angle));
            }
            if (group.cyclic()) {
                frames[group.id()] = new Box(cx - radius - 22, cy - radius - 22, radius * 2 + 44, radius * 2 + 44);
                loops.add(new Ring(group.id(), frames[group.id()]));
            }
        }
        PlanLayerRoutes between = null;
        double originY = 0;
        if (!external.isEmpty()) {
            int[] column = new int[positions.length];
            List<List<Integer>> layers = new ArrayList<>();
            for (int c = 0; c <= maxRank; c++) layers.add(new ArrayList<>());
            for (var group : topology.groups()) {
                int c = rank[group.id()];
                for (int v : group.nodes()) column[v] = c;
                layers.get(c).addAll(group.nodes());
            }
            var fixed = loops.isEmpty() ? null : new PlanLayerRoutes.FixedColumns(positions, columnX, widths, heights, maxHeight);
            between = new PlanLayerRoutes(external, v -> v, column, layers, fixed);
            if (fixed == null) {
                originY = between.height / 2 - between.middle;
                for (int v = 0; v < positions.length; v++) {
                    Point p = between.offset(v, column[v]);
                    positions[v] = new Point(p.x + between.width / 2, p.y + between.height / 2);
                }
            }
        }
        points = List.of(positions);
        // The topmost/bottommost slot needs the outer track, regardless of
        // recipe registration order. Inner slots turn back towards the frame first.
        for (var ring : loops) {
            if (clearance[ring.group] == 0) continue;
            double center = ring.bounds.y + ring.bounds.height / 2;
            var slots = new ArrayList<>(topology.groups().get(ring.group).nodes());
            slots.removeIf(v -> track[v] == 0);
            slots.sort(Comparator.comparingDouble(v -> Math.abs(points.get(v).y - center)));
            int next = 4;
            for (int v : slots) {
                int span = track[v];
                track[v] = next;
                next += span;
            }
        }
        List<Link> paths = new ArrayList<>();
        for (var edge : topology.edges()) {
            Point from = points.get(edge.from()), to = points.get(edge.to());
            boolean cycle = topology.groupOf(edge.from()) == topology.groupOf(edge.to());
            List<Point> path = new ArrayList<>();
            var branch = branches[topology.groupOf(edge.from())];
            if (cycle && branch != null) {
                branch.route(path, edge, from, to);
            } else if (cycle) {
                double dx = to.x - from.x, dy = to.y - from.y, length = Math.hypot(dx, dy);
                // Directed quadratic arcs separate A->recipe and recipe->A instead of
                // drawing two arrows on the same segment. The direction determines the side.
                double bend = Math.min(36, length * 0.45);
                double cx = (from.x + to.x) / 2 - dy / length * bend;
                double cy = (from.y + to.y) / 2 + dx / length * bend;
                for (int i = 1; i < 16; i++) {
                    double t = i / 16.0, u = 1 - t;
                    Point p = new Point(u * u * from.x + 2 * u * t * cx + t * t * to.x,
                            u * u * from.y + 2 * u * t * cy + t * t * to.y);
                    if (extent(from, p) >= 15 && extent(to, p) >= 15) path.add(p);
                }
                // Tight diagonal neighbours can hide every sample inside their square slots.
                if (path.isEmpty()) path.add(new Point((from.x + to.x) / 2 - dy * 0.32, (from.y + to.y) / 2 + dx * 0.32));
                path.add(0, port(from, path.get(0)));
                path.add(port(to, path.get(path.size() - 1)));
            } else {
                between.route(path, edge, from, to, originY);
                int a = topology.groupOf(edge.from()), b = topology.groupOf(edge.to());
                if (frames[a] != null) {
                    attach(path, from, frames[a], branches[a] == null, track[edge.from()], true);
                    track[edge.from()] += 4;
                }
                if (frames[b] != null) {
                    attach(path, to, frames[b], branches[b] == null, track[edge.to()], false);
                    track[edge.to()] += 4;
                }
            }
            Box box = new Box(from.x, from.y, 0, 0);
            for (Point p : path) box = box.union(new Box(p.x, p.y, 0, 0));
            paths.add(new Link(edge, List.copyOf(path), cycle, box));
        }
        links = List.copyOf(paths);
        rings = List.copyOf(loops);
        nodeIndex = new Index(points.stream().map(p -> new Box(p.x - 24, p.y - 16, 48, 40)).toList());
        linkIndex = new Index(links.stream().map(Link::bounds).toList());
        ringIndex = new Index(rings.stream().map(Ring::bounds).toList());
        Box area = rings.isEmpty() ? nodeIndex.bounds() : nodeIndex.bounds().union(ringIndex.bounds());
        bounds = links.isEmpty() ? area : area.union(linkIndex.bounds());
    }

    // A horizontal approach to a slot inside a cycle can pass through another
    // slot. Reach the frame first, then use a free gutter or the outside radius.
    private static void attach(List<Point> path, Point slot, Box frame, boolean circular, int track, boolean outgoing) {
        if (!outgoing) Collections.reverse(path);
        Point first = path.get(0), turn = path.get(1);
        double dx = slot.x - (frame.x + frame.width / 2), dy = slot.y - (frame.y + frame.height / 2);
        double side = outgoing ? 1 : -1;
        if (!circular || side * dx <= 0) {
            double sign = dy < -0.001 ? -1 : 1;
            double y = sign < 0 ? frame.y - track : frame.y + frame.height + track;
            double offset = first.y - slot.y;
            double x;
            if (circular) {
                double radius = Math.hypot(dx, dy);
                // Leave room for links going straight out of the opposite side.
                double tangent = offset * 0.6 - side * sign * 10;
                double radial = 22 + tangent * 0.25;
                x = slot.x + (dx * radial - dy * tangent) / radius;
                var elbow = new Point(x, slot.y + (dy * radial + dx * tangent) / radius);
                path.set(0, port(slot, elbow));
                path.add(1, elbow);
            } else {
                // Vertically aligned slots share the same gap. The slot
                // nearest the frame turns first, leaving room for inner slots.
                double depth = (Math.abs(dy) + offset) / frame.height;
                x = slot.x + side * (24 - 16 * depth);
                path.set(0, new Point(slot.x + side * 5 + offset * 0.5, slot.y + sign * 13));
                path.add(1, new Point(x, slot.y + sign * (21 + offset * 0.5)));
            }
            path.set(2, new Point(turn.x, y));
            path.add(2, new Point(x, y));
        }
        if (!outgoing) Collections.reverse(path);
    }

    private static double extent(Point center, Point p) {
        return Math.max(Math.abs(p.x - (int) center.x), Math.abs(p.y - (int) center.y));
    }

    private static Point port(Point center, Point toward) {
        double x = (int) center.x, y = (int) center.y;
        double offset = toward.x < x && toward.y < y ? 14.5 : 12.5;
        double scale = offset / extent(center, toward);
        return new Point(x + (toward.x - x) * scale, y + (toward.y - y) * scale);
    }

    public List<Point> points() {
        return points;
    }

    public List<Link> links() {
        return links;
    }

    public List<Ring> rings() {
        return rings;
    }

    public Box bounds() {
        return bounds;
    }

    public List<Integer> visibleNodes(Box viewport) {
        return nodeIndex.query(viewport);
    }

    public List<Integer> visibleNodes(Box viewport, int limit, IntPredicate included) {
        return nodeIndex.query(viewport, limit, included);
    }

    public List<Integer> visibleLinks(Box viewport) {
        return linkIndex.query(viewport);
    }

    public List<Integer> visibleRings(Box viewport) {
        return ringIndex.query(viewport);
    }

    /** Bounding-volume tree: rendering work follows the viewport, not total plan size. */
    static final class Index {

        private record Branch(Box box, Branch left, Branch right, List<Integer> items) {}

        private final List<Box> boxes;
        private final Branch root;

        Index(List<Box> boxes) {
            this.boxes = boxes;
            List<Integer> ids = new ArrayList<>();
            for (int i = 0; i < boxes.size(); i++) ids.add(i);
            root = ids.isEmpty() ? null : build(ids);
        }

        private Branch build(List<Integer> ids) {
            Box box = boxes.get(ids.get(0));
            for (int id : ids) box = box.union(boxes.get(id));
            if (ids.size() <= 8) return new Branch(box, null, null, List.copyOf(ids));
            boolean horizontal = box.width >= box.height;
            ids.sort(Comparator.comparingDouble(id -> horizontal ? boxes.get(id).x + boxes.get(id).width / 2 : boxes.get(id).y + boxes.get(id).height / 2));
            int half = ids.size() / 2;
            return new Branch(box, build(ids.subList(0, half)), build(ids.subList(half, ids.size())), List.of());
        }

        Box bounds() {
            return root == null ? new Box(0, 0, 1, 1) : root.box;
        }

        List<Integer> query(Box view) {
            return query(view, Integer.MAX_VALUE, id -> true);
        }

        List<Integer> query(Box view, int limit, IntPredicate included) {
            List<Integer> result = new ArrayList<>();
            if (root == null || limit <= 0) return result;
            Deque<Branch> pending = new ArrayDeque<>();
            pending.push(root);
            while (!pending.isEmpty()) {
                Branch branch = pending.pop();
                if (!branch.box.intersects(view)) continue;
                if (branch.left != null) {
                    pending.push(branch.left);
                    pending.push(branch.right);
                } else for (int id : branch.items) if (boxes.get(id).intersects(view) && included.test(id)) {
                    result.add(id);
                    if (result.size() >= limit) return result;
                }
            }
            return result;
        }
    }
}
