package com.randomseasons.datapush;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads the turn arrow of a Google Maps notification: the picture is compared with drawn
 * reference arrows. Returns "" when it is not clearly one of them - a wrong side is worse than none.
 * Plain Java without Android classes, so it can be tested on a PC.
 */
final class TurnArrow {
    static final String STRAIGHT = "go STRAIGHT";
    static final String ROUNDABOUT = "ROUNDABOUT, check phone";
    private static final int N = 40;
    private static final double MAX_SCORE = 2.0, MARGIN = 1.35, MAX_FAR = 7;

    private static final class Tpl {
        final String word; final int side; final double aspect; final boolean[] mask; final double[] dist;
        Tpl(String word, int side, double aspect, boolean[] mask) {
            this.word = word; this.side = side; this.aspect = aspect; this.mask = mask; this.dist = distances(mask);
        }
    }

    private static List<Tpl> templates;

    private TurnArrow() {}

    static String read(int[] argb, int w, int h) {
        double[] v = strength(argb, w, h);
        double max = 0;
        for (double x : v) max = Math.max(max, x);
        if (max < 40) return "";
        boolean[] bright = new boolean[w * h], all = new boolean[w * h];
        for (int i = 0; i < v.length; i++) { bright[i] = v[i] > 0.6 * max; all[i] = v[i] > 0.15 * max; }

        int[] box = box(all, w, h);
        if (box == null) return "";
        double holes = holeShare(all, w, h, box);
        boolean round = roundHole(all, w, h);
        // a ring that is not a symmetric sign (a destination pin also has a hole)
        if (holes > 0.06) return round && mirrorDiff(bright, w, h) > 0.12 ? ROUNDABOUT : "";

        box = box(bright, w, h);
        if (box == null) return "";
        int bw = box[2] - box[0] + 1, bh = box[3] - box[1] + 1;
        if (bw < w / 8 && bh < h / 8) return "";
        double aspect = bw / (double) bh;
        boolean[] m = fit(bright, w, box);
        double[] md = distances(m);

        Tpl best = null;
        double bestS = 1e9, far = 1e9;
        double[] bySide = {1e9, 1e9, 1e9};
        for (Tpl t : templates()) {
            double r = aspect / t.aspect;
            if (r < 0.6 || r > 1.67) continue;
            double s = Math.max(mean(m, t.dist), mean(t.mask, md));
            bySide[t.side + 1] = Math.min(bySide[t.side + 1], s);
            if (s < bestS) { bestS = s; best = t; far = Math.max(worst(m, t.dist), worst(t.mask, md)); }
        }
        if (best == null || bestS > MAX_SCORE || far > MAX_FAR) return "";
        for (int i = 0; i < 3; i++) if (i != best.side + 1 && bySide[i] < bestS * MARGIN + 0.2) return "";
        return best.word;
    }

    /** Maps draws the roads you don't take in a faded colour: the arrow stands for a junction. */
    static boolean hasSideRoad(int[] argb, int w, int h) {
        double[] v = strength(argb, w, h);
        double max = 0;
        for (double x : v) max = Math.max(max, x);
        if (max < 40) return false;
        // the soft edge of a line is one pixel thin, so only pixels surrounded by faded ones count
        int n = 0;
        for (int y = 1; y < h - 1; y++) for (int x = 1; x < w - 1; x++) {
            int i = y * w + x;
            boolean in = true;
            for (int j : new int[]{i, i - 1, i + 1, i - w, i + w}) in &= v[j] > 0.2 * max && v[j] < 0.7 * max;
            if (in) n++;
        }
        return n > w * h / 300;
    }

    /** How much each pixel belongs to the drawing: opacity, or difference from the background when there is no transparency. */
    private static double[] strength(int[] p, int w, int h) {
        int clear = 0;
        for (int c : p) if ((c >>> 24) < 40) clear++;
        double[] v = new double[p.length];
        if (clear > p.length / 10) {
            for (int i = 0; i < p.length; i++) v[i] = p[i] >>> 24;
        } else {
            int bg = p[0];
            for (int i = 0; i < p.length; i++) {
                int c = p[i];
                v[i] = (Math.abs((c >> 16 & 255) - (bg >> 16 & 255)) + Math.abs((c >> 8 & 255) - (bg >> 8 & 255)) + Math.abs((c & 255) - (bg & 255))) / 3.0;
            }
        }
        return v;
    }

    private static int[] box(boolean[] m, int w, int h) {
        int x0 = w, y0 = h, x1 = -1, y1 = -1;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) if (m[y * w + x]) {
            x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y);
        }
        return x1 < 0 ? null : new int[]{x0, y0, x1, y1};
    }

    /** Stretches the drawing to an N x N square. */
    private static boolean[] fit(boolean[] m, int w, int[] b) {
        boolean[] o = new boolean[N * N];
        int bw = b[2] - b[0] + 1, bh = b[3] - b[1] + 1;
        for (int y = 0; y < N; y++) for (int x = 0; x < N; x++)
            o[y * N + x] = m[(b[1] + (int) ((y + 0.5) * bh / N)) * w + b[0] + (int) ((x + 0.5) * bw / N)];
        return o;
    }

    /** The enclosed background is a circle (the island of a roundabout), not some other closed shape. */
    private static boolean roundHole(boolean[] m, int w, int h) {
        boolean[] hole = holes(m, w, h);
        int[] b = box(hole, w, h);
        if (b == null) return false;
        double bw = b[2] - b[0] + 1, bh = b[3] - b[1] + 1;
        int n = 0, off = 0;
        for (int y = b[1]; y <= b[3]; y++) for (int x = b[0]; x <= b[2]; x++) {
            double ex = (x - b[0] + 0.5) / bw * 2 - 1, ey = (y - b[1] + 0.5) / bh * 2 - 1;
            if (hole[y * w + x] != (ex * ex + ey * ey <= 1)) off++;
            n++;
        }
        return bw / bh > 0.75 && bw / bh < 1.33 && off < 0.12 * n;
    }

    private static double worst(boolean[] m, double[] dist) {
        double d = 0;
        for (int i = 0; i < m.length; i++) if (m[i]) d = Math.max(d, dist[i]);
        return d;
    }

    /** Share of the box that is background fully enclosed by the drawing. */
    private static double holeShare(boolean[] m, int w, int h, int[] b) {
        int n = 0;
        for (boolean x : holes(m, w, h)) if (x) n++;
        return n / (double) ((b[2] - b[0] + 1) * (b[3] - b[1] + 1));
    }

    private static boolean[] holes(boolean[] m, int w, int h) {
        boolean[] seen = new boolean[w * h];
        int[] stack = new int[w * h];
        int n = 0;
        for (int i = 0; i < w * h; i++) {
            int x = i % w, y = i / w;
            if ((x == 0 || y == 0 || x == w - 1 || y == h - 1) && !m[i]) { seen[i] = true; stack[n++] = i; }
        }
        while (n > 0) {
            int i = stack[--n], x = i % w, y = i / w;
            for (int k = 0; k < 4; k++) {
                int nx = x + (k == 0 ? 1 : k == 1 ? -1 : 0), ny = y + (k == 2 ? 1 : k == 3 ? -1 : 0);
                if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                int j = ny * w + nx;
                if (!seen[j] && !m[j]) { seen[j] = true; stack[n++] = j; }
            }
        }
        boolean[] hole = new boolean[w * h];
        for (int i = 0; i < w * h; i++) hole[i] = !m[i] && !seen[i];
        return hole;
    }

    private static double mirrorDiff(boolean[] m, int w, int h) {
        int[] b = box(m, w, h);
        if (b == null) return 0;
        boolean[] f = fit(m, w, b);
        int d = 0;
        for (int y = 0; y < N; y++) for (int x = 0; x < N; x++) if (f[y * N + x] != f[y * N + N - 1 - x]) d++;
        return d / (double) (N * N);
    }

    private static double mean(boolean[] m, double[] dist) {
        double s = 0; int n = 0;
        for (int i = 0; i < m.length; i++) if (m[i]) { s += dist[i]; n++; }
        return n == 0 ? 1e9 : s / n;
    }

    /** Distance of every cell to the nearest drawn cell (two-pass, close enough). */
    private static double[] distances(boolean[] m) {
        double[] d = new double[N * N];
        for (int i = 0; i < d.length; i++) d[i] = m[i] ? 0 : 1e6;
        for (int y = 0; y < N; y++) for (int x = 0; x < N; x++) { near(d, x, y, -1, 0, 1); near(d, x, y, 0, -1, 1); near(d, x, y, -1, -1, 1.414); near(d, x, y, 1, -1, 1.414); }
        for (int y = N - 1; y >= 0; y--) for (int x = N - 1; x >= 0; x--) { near(d, x, y, 1, 0, 1); near(d, x, y, 0, 1, 1); near(d, x, y, 1, 1, 1.414); near(d, x, y, -1, 1, 1.414); }
        return d;
    }

    private static void near(double[] d, int x, int y, int dx, int dy, double c) {
        int nx = x + dx, ny = y + dy;
        if (nx < 0 || ny < 0 || nx >= N || ny >= N) return;
        d[y * N + x] = Math.min(d[y * N + x], d[ny * N + nx] + c);
    }

    // ---------------- reference arrows, drawn as lines on a 24 x 24 field ----------------

    private static synchronized List<Tpl> templates() {
        if (templates != null) return templates;
        List<Tpl> l = new ArrayList<>();
        for (int solid = 0; solid < 2; solid++) for (double k = 0; k <= 4; k += 2) {
            add(l, "turn", 1, solid == 1, new double[]{7, 21 - k, 7, 10, 7.6, 8.6, 9, 8, 19, 8});
            add(l, "slight", 1, solid == 1, new double[]{8, 21 - k, 8, 14, 17, 5});
            add(l, "slight", 1, solid == 1, new double[]{8, 21 - k, 8, 11, 15, 4});
            add(l, "sharp", 1, solid == 1, new double[]{7, 21 - k, 7, 4, 17, 14});
            add(l, "sharp", 1, solid == 1, new double[]{7, 21, 7, 6 + k / 2, 15, 14 + k / 2});
            add(l, "uturn", 1, solid == 1, new double[]{6, 21, 6, 9, 7.5, 5.5, 11, 4, 14.5, 5.5, 16, 9, 16, 13 + k / 2});
            add(l, "straight", 0, solid == 1, new double[]{12, 21 - k, 12, 4});
            // the road bends a little at a junction, but the way is straight on
            add(l, "straight", 0, solid == 1, new double[]{17.5, 21 - k / 2, 16.5, 16, 13.2, 12.4, 12, 10, 12, 3});
        }
        return templates = l;
    }

    private static void add(List<Tpl> out, String kind, int side, boolean solid, double[] line) {
        List<double[]> seg = new ArrayList<>();
        for (int i = 0; i + 3 < line.length; i += 2) seg.add(new double[]{line[i], line[i + 1], line[i + 2], line[i + 3]});
        int e = line.length;
        double tx = line[e - 2], ty = line[e - 1], dx = tx - line[e - 4], dy = ty - line[e - 3], q = Math.hypot(dx, dy);
        dx /= q; dy /= q;
        tx += dx * 0.6; ty += dy * 0.6;
        // head: two strokes going back from the tip at 45 degrees
        double a = kind.equals("straight") && line.length > 4 ? 5.2 : 4.2;
        double lx = tx + a * (-dx - dy), ly = ty + a * (-dy + dx), rx = tx + a * (-dx + dy), ry = ty + a * (-dy - dx);
        if (!solid) { seg.add(new double[]{tx, ty, lx, ly}); seg.add(new double[]{tx, ty, rx, ry}); }
        else for (double f = 0; f <= 1; f += 0.1) seg.add(new double[]{tx, ty, lx + (rx - lx) * f, ly + (ry - ly) * f});
        int s = 192;
        boolean[] big = new boolean[s * s];
        for (int y = 0; y < s; y++) for (int x = 0; x < s; x++) {
            double px = x * 30.0 / s - 3, py = y * 30.0 / s - 3;
            for (double[] g : seg) if (toLine(px, py, g) < 1.1) { big[y * s + x] = true; break; }
        }
        int[] b = box(big, s, s);
        double aspect = (b[2] - b[0] + 1.0) / (b[3] - b[1] + 1.0);
        boolean[] m = fit(big, s, b);
        out.add(new Tpl(word(kind, side), side, aspect, m));
        if (side == 0 && line.length == 4) return;
        boolean[] f = new boolean[N * N];
        for (int y = 0; y < N; y++) for (int x = 0; x < N; x++) f[y * N + x] = m[y * N + N - 1 - x];
        out.add(new Tpl(word(kind, -side), -side, aspect, f));
    }

    private static String word(String kind, int side) {
        String s = side > 0 ? "RIGHT" : "LEFT";
        switch (kind) {
            case "straight": return STRAIGHT;
            case "uturn": return "make a U-TURN";
            default: return kind + " " + s;
        }
    }

    private static double toLine(double x, double y, double[] g) {
        double dx = g[2] - g[0], dy = g[3] - g[1], q = dx * dx + dy * dy;
        double t = q == 0 ? 0 : Math.max(0, Math.min(1, ((x - g[0]) * dx + (y - g[1]) * dy) / q));
        return Math.hypot(x - g[0] - t * dx, y - g[1] - t * dy);
    }
}
