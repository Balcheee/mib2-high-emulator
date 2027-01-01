package emu.gles;

/** A picture for the shaders: one side, or the six sides of a cube. Colors are red in the lowest byte, then green, blue, alpha. */
public final class Texture {
    static final int NEAREST = 0x2600, REPEAT = 0x2901, MIRRORED = 0x8370;
    final int[][] sides = new int[6][];
    int w, h, wrapS = REPEAT, wrapT = REPEAT, filter = 0x2601;
    boolean opaque;

    void size(int side, int width, int height) { if (sides[side] == null || w != width || h != height) sides[side] = new int[width * height]; w = width; h = height; }

    private static int floor(float x) { int i = (int) x; return x < i ? i - 1 : i; }
    private static int wrap(int i, int n, int how) {
        if (i >= 0 && i < n) return i;
        if (how == REPEAT) { i %= n; return i < 0 ? i + n : i; }
        if (how == MIRRORED) { i = Math.floorMod(i, 2 * n); return i < n ? i : 2 * n - 1 - i; }
        return i < 0 ? 0 : i >= n ? n - 1 : i;
    }

    /** the color at a place from 0 to 1, mixed from its four neighbours */
    public void at(float u, float v, float[] f) { look(sides[0], u, v, f, wrapS, wrapT); }

    private void look(int[] p, float u, float v, float[] f, int ws, int wt) {
        if (p == null) { f[0] = f[1] = f[2] = 0; f[3] = 1; return; }
        if (filter == NEAREST) { one(p[wrap((int) Math.floor(v * h), h, wt) * w + wrap((int) Math.floor(u * w), w, ws)], f); return; }
        float x = u * w - 0.5f, y = v * h - 0.5f; int x0 = floor(x), y0 = floor(y); float fx = x - x0, fy = y - y0;
        int r0 = wrap(y0, h, wt) * w, r1 = wrap(y0 + 1, h, wt) * w, c0 = wrap(x0, w, ws), c1 = wrap(x0 + 1, w, ws), a = p[r0 + c0], b = p[r0 + c1], c = p[r1 + c0], d = p[r1 + c1];
        if (a == b && a == c && a == d) { one(a, f); return; }
        float gy = fy * (1 / 255f), gx = (1 - fy) * (1 / 255f), wb = fx * gx, wa = gx - wb, wd = fx * gy, wc = gy - wd;
        f[0] = (a & 255) * wa + (b & 255) * wb + (c & 255) * wc + (d & 255) * wd; f[1] = (a >>> 8 & 255) * wa + (b >>> 8 & 255) * wb + (c >>> 8 & 255) * wc + (d >>> 8 & 255) * wd;
        f[2] = (a >>> 16 & 255) * wa + (b >>> 16 & 255) * wb + (c >>> 16 & 255) * wc + (d >>> 16 & 255) * wd; f[3] = opaque ? 1 : (a >>> 24) * wa + (b >>> 24) * wb + (c >>> 24) * wc + (d >>> 24) * wd;
    }
    private void one(int a, float[] f) { f[0] = (a & 255) / 255f; f[1] = (a >>> 8 & 255) / 255f; f[2] = (a >>> 16 & 255) / 255f; f[3] = opaque ? 1 : (a >>> 24) / 255f; }

    /** the color a cube shows in this direction */
    public void cube(float x, float y, float z, float[] f) {
        float ax = Math.abs(x), ay = Math.abs(y), az = Math.abs(z), m, s, t; int side;
        if (ax >= ay && ax >= az) { m = ax; side = x > 0 ? 0 : 1; s = x > 0 ? -z : z; t = -y; } else if (ay >= az) { m = ay; side = y > 0 ? 2 : 3; s = x; t = y > 0 ? z : -z; } else { m = az; side = z > 0 ? 4 : 5; s = z > 0 ? x : -x; t = -y; }
        if (m == 0) m = 1; look(sides[side], (s / m + 1) / 2, (t / m + 1) / 2, f, 0x812f, 0x812f);
    }

    // ---- ETC1: blocks of 4 x 4 points in 8 bytes, two base colors and a brightness for each point
    private static final int[][] LIGHT = {{2, 8}, {5, 17}, {9, 29}, {13, 42}, {18, 60}, {24, 80}, {33, 106}, {47, 183}};
    void etc1(int side, byte[] b, int at) {
        int[] p = sides[side];
        for (int y = 0; y < h; y += 4) for (int x = 0; x < w; x += 4, at += 8) {
            int hi = (b[at] & 255) << 24 | (b[at + 1] & 255) << 16 | (b[at + 2] & 255) << 8 | b[at + 3] & 255, lo = (b[at + 4] & 255) << 24 | (b[at + 5] & 255) << 16 | (b[at + 6] & 255) << 8 | b[at + 7] & 255; int[] c1 = new int[3], c2 = new int[3];
            for (int k = 0; k < 3; k++) { int s = 24 - 8 * k; if ((hi & 2) != 0) { int q = hi >>> s + 3 & 31, d = (hi >>> s & 7) << 29 >> 29; c1[k] = q << 3 | q >> 2; q = q + d & 31; c2[k] = q << 3 | q >> 2; } else { c1[k] = (hi >>> s + 4 & 15) * 17; c2[k] = (hi >>> s & 15) * 17; } }
            int[] l1 = LIGHT[hi >>> 5 & 7], l2 = LIGHT[hi >>> 2 & 7]; boolean flip = (hi & 1) != 0;
            for (int i = 0; i < 16; i++) { int px = i >> 2, py = i & 3; if (x + px >= w || y + py >= h) continue; boolean second = flip ? py >= 2 : px >= 2; int[] c = second ? c2 : c1; int l = (second ? l2 : l1)[lo >>> i & 1]; if ((lo >>> 16 + i & 1) != 0) l = -l; p[(y + py) * w + x + px] = clip(c[0] + l) | clip(c[1] + l) << 8 | clip(c[2] + l) << 16 | 0xff000000; }
        }
    }
    private static int clip(int x) { return x < 0 ? 0 : Math.min(x, 255); }
}
