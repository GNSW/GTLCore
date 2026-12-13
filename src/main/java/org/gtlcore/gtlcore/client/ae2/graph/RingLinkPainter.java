package org.gtlcore.gtlcore.client.ae2.graph;

import org.cgse.core.PlanGraphLayout.Link;
import org.cgse.core.PlanGraphLayout.Point;

import java.util.List;

/** Draws one complete edge at a time so a crossing never looks like a junction. */
final class RingLinkPainter {

    private static final int RING_BACKGROUND = 0xFFDCD6E4;
    private static final int RING_ACCENT = 0xFF786296;
    private static final int OUTPUT = 0xFF246E74;

    @FunctionalInterface
    interface Stroke {

        void draw(double ax, double ay, double bx, double by, int color, double half);
    }

    private RingLinkPainter() {}

    static void draw(Link link, List<Point> nodes, boolean fromRecipe, int color, boolean selected, double scale, double half, Stroke stroke) {
        var points = link.path();
        int last = points.size() - 1;
        boolean arrows = selected || scale >= 0.5;
        if (!link.cyclic() || !arrows) {
            for (int i = 1; i <= last; i++) line(points.get(i - 1), points.get(i), color, half, stroke);
            if (arrows) arrow(points.get(last - 1), points.get(last), 4, color, half, stroke);
            return;
        }

        var from = nodes.get(link.edge().from());
        var to = nodes.get(link.edge().to());
        // The layout clips against a circle. In the GUI the slots are squares,
        // with a badge above the upper left corner. Skip samples inside them
        // so the final segment cannot point back out of the destination.
        int first = 1, end = last - 1;
        while (first <= end && extent(from, points.get(first)) < 15) first++;
        while (end >= first && extent(to, points.get(end)) < 15) end--;
        if (first > end) {
            // Closely spaced diagonal slots can hide every interior sample.
            // Keep the original side of the arc so reciprocal edges stay apart.
            double dx = to.x() - from.x(), dy = to.y() - from.y();
            points = List.of(new Point((from.x() + to.x()) / 2 - dy * 0.32, (from.y() + to.y()) / 2 + dx * 0.32));
            first = end = 0;
        }
        var start = port(from, points.get(first));
        var finish = port(to, points.get(end));
        double span = Math.hypot(finish.x() - start.x(), finish.y() - start.y());
        int ink = color;
        if (selected) ink = fromRecipe ? 0xFF006478 : 0xFFAE430D;
        else if (fromRecipe && color == RING_ACCENT) ink = OUTPUT;

        double width = selected ? Math.max(0.85, half * 1.6) : Math.max(0.45, half);
        // One continuous background stroke under the foreground leaves a
        // narrow gap in lower edges. Only long arcs need an extra direction cue.
        if (selected || span >= 34)
            arc(points, first, end, start, finish, span, RING_BACKGROUND, width + Math.max(1, half * 1.7), stroke);
        arc(points, first, end, start, finish, span, ink, width, stroke);
    }

    private static double extent(Point center, Point p) {
        return Math.max(Math.abs(p.x() - (int) center.x()), Math.abs(p.y() - (int) center.y()));
    }

    private static Point port(Point center, Point tip) {
        double x = (int) center.x(), y = (int) center.y();
        double offset = tip.x() < x && tip.y() < y ? 14.5 : 12.5;
        double ratio = offset / extent(center, tip);
        return new Point(x + (tip.x() - x) * ratio, y + (tip.y() - y) * ratio);
    }

    private static void arc(List<Point> points, int first, int end, Point start, Point finish, double span,
                            int color, double half, Stroke stroke) {
        var previous = start;
        for (int i = first; i <= end; i++) {
            var next = points.get(i);
            line(previous, next, color, half, stroke);
            if (span >= 96 && i == (first + end) / 2) arrow(previous, next, 4, color, half, stroke);
            previous = next;
        }
        line(previous, finish, color, half, stroke);
        arrow(previous, finish, Math.max(2.5, Math.min(5, span * 0.45)), color, half, stroke);
    }

    private static void line(Point a, Point b, int color, double half, Stroke stroke) {
        stroke.draw(a.x(), a.y(), b.x(), b.y(), color, half);
    }

    private static void arrow(Point before, Point tip, double size, int color, double half, Stroke stroke) {
        double dx = tip.x() - before.x(), dy = tip.y() - before.y();
        double length = Math.hypot(dx, dy);
        if (length < 0.001) return;
        double ux = dx / length * size, uy = dy / length * size;
        stroke.draw(tip.x(), tip.y(), tip.x() - ux - uy * 0.7, tip.y() - uy + ux * 0.7, color, half);
        stroke.draw(tip.x(), tip.y(), tip.x() - ux + uy * 0.7, tip.y() - uy - ux * 0.7, color, half);
    }
}
