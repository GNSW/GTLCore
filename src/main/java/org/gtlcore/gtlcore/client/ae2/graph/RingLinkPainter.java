package org.gtlcore.gtlcore.client.ae2.graph;

import org.cgse.core.PlanGraphLayout.Link;
import org.cgse.core.PlanGraphLayout.Point;

/** Paint the routed path without erasing other links at crossings. */
final class RingLinkPainter {

    private static final int RING_ACCENT = 0xFF786296;
    private static final int OUTPUT = 0xFF246E74;

    @FunctionalInterface
    interface Stroke {

        void draw(double ax, double ay, double bx, double by, int color, double half);
    }

    private RingLinkPainter() {}

    static void draw(Link link, int incoming, boolean fromRecipe, int color, boolean selected, double scale, double half, Stroke stroke) {
        var points = link.path();
        int last = points.size() - 1;
        boolean arrows = selected || scale >= 0.5;
        int ink = color;
        if (selected) ink = fromRecipe ? 0xFF006478 : 0xFFAE430D;
        else if (fromRecipe && color == RING_ACCENT) ink = OUTPUT;

        double width = selected ? Math.max(0.85, half * 1.6) : link.cyclic() && arrows ? Math.max(0.45, half) : half;
        for (int i = 1; i <= last; i++) {
            var a = points.get(i - 1);
            var b = points.get(i);
            stroke.draw(a.x(), a.y(), b.x(), b.y(), ink, width);
        }
        if (arrows) {
            var tip = points.get(last);
            var start = points.get(0);
            double span = Math.hypot(tip.x() - start.x(), tip.y() - start.y());
            double size = Math.max(2.5, Math.min(4, span * 0.45));
            // Fit the wings between neighbouring ports on a busy input face.
            double wing = Math.min(size * 0.7, 6.0 / Math.max(1, incoming - 1));
            arrow(points.get(last - 1), tip, size, wing, ink, width, stroke);
        }
    }

    private static void arrow(Point before, Point tip, double size, double wing, int color, double half, Stroke stroke) {
        double dx = tip.x() - before.x(), dy = tip.y() - before.y();
        double length = Math.hypot(dx, dy);
        if (length < 0.001) return;
        double ux = dx / length, uy = dy / length;
        double x = tip.x() - ux * size, y = tip.y() - uy * size;
        stroke.draw(tip.x(), tip.y(), x - uy * wing, y + ux * wing, color, half);
        stroke.draw(tip.x(), tip.y(), x + uy * wing, y - ux * wing, color, half);
    }
}
