package org.gtlcore.gtlcore.client.bloom;

import org.gtlcore.gtlcore.config.PbrStyle;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.Objects;

/**
 * Load-time material synthesis. Albedo and authored materials are never modified.
 * Material identity comes from a hash-bound semantic profile, never from RGB or luminance.
 * RGB differences control a small, optional roughness variation within that known material only.
 * Relief comes from a height mask or explicit panel geometry, never brightness.
 */
public final class SurfaceMaterialPixels {

    public record Result(BufferedImage specular, BufferedImage normal) {}

    private SurfaceMaterialPixels() {}

    public static Result generate(BufferedImage base, String category, int frameWidth, int frameHeight,
                                  BufferedImage heightMask, double strength, double normalStrength) {
        return generate(base, category, frameWidth, frameHeight, heightMask, strength, normalStrength, PbrStyle.CLASSIC, false);
    }

    public static Result generate(BufferedImage base, String category, int frameWidth, int frameHeight,
                                  BufferedImage heightMask, double strength, double normalStrength,
                                  PbrStyle style, boolean panel) {
        return generate(base, category, frameWidth, frameHeight, heightMask, strength, normalStrength,
                style, panel, true, true);
    }

    /** Panel shape affects both channels, regardless of which channel the atlas requested. */
    static Result generate(BufferedImage base, String category, int frameWidth, int frameHeight,
                           BufferedImage heightMask, double strength, double normalStrength,
                           PbrStyle style, boolean panel, boolean writeSpecular, boolean writeNormal) {
        Objects.requireNonNull(base, "base");
        bounded(strength);
        bounded(normalStrength);
        int baseline, reflectance;
        switch (category) {
            case "metal" -> {
                baseline = 120;
                reflectance = 255;
            }
            case "paint" -> {
                baseline = 96;
                reflectance = 10;
            }
            case "glass" -> {
                baseline = 190;
                reflectance = 10;
            }
            default -> throw new IllegalArgumentException("Unknown material category");
        }
        int w = base.getWidth(), h = base.getHeight();
        if (frameWidth < 1 || frameHeight < 1 || w % frameWidth != 0 || h % frameHeight != 0)
            throw new IllegalArgumentException("Invalid frame layout");
        if (heightMask != null && (heightMask.getWidth() != w || heightMask.getHeight() != h || w != frameWidth || h != frameHeight))
            throw new IllegalArgumentException("Height masks require one exact static frame");
        boolean glass = category.equals("glass");
        panel &= !glass && style != PbrStyle.CLASSIC && frameWidth >= 7 && frameHeight >= 7;
        var specular = writeSpecular ? new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB) : null;
        boolean relief = writeNormal && !glass && (heightMask != null || panel && normalStrength > 0);
        var normal = relief ? new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB) : null;
        if (!writeSpecular && !relief) return new Result(null, null);
        int[] specularData = writeSpecular ? ((DataBufferInt) specular.getRaster().getDataBuffer()).getData() : null;
        int[] normalData = relief ? ((DataBufferInt) normal.getRaster().getDataBuffer()).getData() : null;
        int[] pixels = base.getRGB(0, 0, w, h, null, 0, w);
        int[] heights = heightMask == null ? null : heightMask.getRGB(0, 0, w, h, null, 0, w);
        // Compute each local material texel once. Its roughness and normal are invariant
        // across the animation, even if the albedo changes hue or a hole appears in one frame.
        for (int y = 0; y < frameHeight; y++) for (int x = 0; x < frameWidth; x++) {
            double sum = 0;
            int samples = 0;
            boolean solid = relief && x > 0 && y > 0 && x + 1 < frameWidth && y + 1 < frameHeight;
            for (int v = y; v < h; v += frameHeight) for (int u = x; u < w; u += frameWidth) {
                int i = v * w + u;
                if (solid && !opaqueCross(pixels, i, w)) solid = false;
                // Scharr also samples the diagonals. A hole must not contribute its hidden height.
                if (solid && heights != null && style != PbrStyle.CLASSIC &&
                        (pixels[i - w - 1] & pixels[i - w + 1] & pixels[i + w - 1] & pixels[i + w + 1]) >>> 24 != 255)
                    solid = false;
                if (!writeSpecular || glass || strength == 0 || pixels[i] >>> 24 == 0) continue;
                sum += edge(pixels, i, x, y, w, frameWidth, frameHeight);
                samples++;
            }
            double detail = samples == 0 ? 0 : Math.min(1.0, 4.0 * sum / samples);
            int dx = Math.min(x, frameWidth - 1 - x), dy = Math.min(y, frameHeight - 1 - y);
            int band = Math.min(dx, dy);
            // Smooth rim, recessed rougher seam. Keep reflective identity in G and avoid
            // stochastic roughness in glass or at atlas tile boundaries.
            double finish = glass ? 0 : 8 - 24 * detail;
            if (panel) finish += band == 1 ? 14 : band == 2 ? -12 : 0;
            int smooth = (int) Math.round(baseline + style.polish + strength * style.detail * finish);
            int material = 0xff000000 | smooth << 16 | reflectance << 8;
            int vector = 0xff8080ff;
            if (solid && normalStrength > 0) {
                if (heights != null) {
                    int i = y * w + x;
                    double gx = slope(heights, i, 1, w, style);
                    double gy = slope(heights, i, w, 1, style);
                    vector = normal(gx, gy, normalStrength * style.relief);
                } else if (band <= 2) {
                    // Frame-local bevel. The outer texels, interior and cutouts stay flat.
                    double slope = band == 1 ? 0.145 : -0.105;
                    double gx = dx == band ? (2 * x < frameWidth ? -slope : slope) : 0;
                    double gy = dy == band ? (2 * y < frameHeight ? -slope : slope) : 0;
                    vector = normal(gx, gy, normalStrength * style.relief * (dx == dy ? 0.70710678 : 1));
                }
            }
            for (int v = y; v < h; v += frameHeight) for (int u = x; u < w; u += frameWidth) {
                int i = v * w + u;
                if (specularData != null) specularData[i] = pixels[i] >>> 24 == 0 ? 0xff000000 : material;
                if (normalData != null) normalData[i] = vector;
            }
        }
        return new Result(specular, normal);
    }

    private static boolean opaqueCross(int[] p, int i, int w) {
        return (p[i] & p[i - 1] & p[i + 1] & p[i - w] & p[i + w]) >>> 24 == 255;
    }

    private static double slope(int[] heights, int i, int axis, int cross, PbrStyle style) {
        int delta = (heights[i - axis] & 255) - (heights[i + axis] & 255);
        if (style == PbrStyle.CLASSIC) return Math.max(-0.12, Math.min(0.12, delta / 128.0));
        // Scharr derivative on an explicit height map, with a smooth limit for large steps.
        int a = (heights[i - axis - cross] & 255) - (heights[i + axis - cross] & 255);
        int b = (heights[i - axis + cross] & 255) - (heights[i + axis + cross] & 255);
        double gradient = (10 * delta + 3 * (a + b)) / (16.0 * 128.0);
        return gradient / Math.sqrt(1 + gradient * gradient / (0.16 * 0.16));
    }

    private static int normal(double x, double y, double strength) {
        // DirectX Y-, with unoccluded AO and zero displacement.
        double scale = strength / Math.sqrt(1 + strength * strength * (x * x + y * y));
        int r = (int) Math.round((x * scale * .5 + .5) * 255);
        int g = (int) Math.round((y * scale * .5 + .5) * 255);
        return 0xff0000ff | r << 16 | g << 8;
    }

    private static void bounded(double value) {
        if (!Double.isFinite(value) || value < 0 || value > 1) throw new IllegalArgumentException("Strength outside [0,1]");
    }

    private static double edge(int[] p, int i, int x, int y, int stride, int fw, int fh) {
        int c = p[i];
        int left = x == 0 ? c : p[i - 1], right = x == fw - 1 ? c : p[i + 1];
        int top = y == 0 ? c : p[i - stride], bottom = y == fh - 1 ? c : p[i + stride];
        int count = sample(left) + sample(right) + sample(top) + sample(bottom);
        if (count == 0) return 0;
        return (difference(c, left) + difference(c, right) + difference(c, top) + difference(c, bottom)) / count;
    }

    private static int sample(int pixel) {
        return pixel >>> 24 == 0 ? 0 : 1;
    }

    private static double difference(int a, int b) {
        if (b >>> 24 == 0) return 0;
        return (Math.abs((a >> 16 & 255) - (b >> 16 & 255)) + Math.abs((a >> 8 & 255) - (b >> 8 & 255)) +
                Math.abs((a & 255) - (b & 255))) / 765.0;
    }
}
