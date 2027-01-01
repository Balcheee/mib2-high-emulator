package emu.gles;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** The part of OpenGL ES 2 that the unit's 3D library uses, drawn by the processor into memory. */
public final class Gles {
    /** something to draw on; the lowest line comes first */
    static final class Target { int w, h; int[] color; float[] depth; }
    private static final class Program { int vertex, fragment; final Map<String, Integer> bound = new HashMap<>(); Shader shader; Glsl names; float[] uniforms; int[] units; final List<String> places = new ArrayList<>(); final List<Integer> at = new ArrayList<>(); }
    private static final class Attribute { boolean on; int buffer, size, type, stride, offset; boolean norm; }
    private static final class Frame { Texture color; float[] depth; }

    public static final int MAX_W = 1600, MAX_H = 960;
    private final Map<Integer, byte[]> buffers = new HashMap<>(); private final Map<Integer, Texture> textures = new HashMap<>(); private final Map<Integer, String> sources = new HashMap<>(); private final Map<Integer, Program> programs = new HashMap<>(); private final Map<Integer, Frame> frames = new HashMap<>(); private final Map<Integer, int[]> stores = new HashMap<>();
    private final Attribute[] attributes = new Attribute[16]; private final Texture[] flat = new Texture[16], cubes = new Texture[16]; private final Texture none = new Texture();
    private int names = 1, unit, array, elements, frame, store; private Program program; private final Map<Integer, Object> shared = new HashMap<>();
    private boolean blend, cull, depthTest, scissor, depthWrite = true; private int source = 1, goal = 0, face = 0x405, depthIs = 0x201, mask = -1, vx, vy, vw = 800, vh = 480, sx, sy, sw = MAX_W, sh = MAX_H; private final float[] clear = new float[4]; private float clearDepth = 1;
    /** what is shown in the end */
    private final Target screen = new Target(); private final Crew crew = new Crew(Math.max(1, Math.min(12, Runtime.getRuntime().availableProcessors() - 2)));
    private final Shaders shaders; private final Consumer<String> log; private final Set<String> said = new HashSet<>();

    public Gles(Shaders shaders, Consumer<String> log) { this.shaders = shaders; this.log = log; for (int i = 0; i < 16; i++) attributes[i] = new Attribute(); screen.w = MAX_W; screen.h = MAX_H; screen.color = new int[MAX_W * MAX_H]; screen.depth = new float[MAX_W * MAX_H]; }
    void unknown(String s) { if (said.add(s)) log.accept("graphics: not known here: " + s); }

    // ---- things with names
    public int name() { return names++; }
    public void shaderSource(int s, String text) { sources.put(s, text); }
    public int createProgram() { programs.put(names, new Program()); return names++; }
    public void attach(int p, int s) { Program q = programs.get(p); String t = sources.getOrDefault(s, ""); if (t.contains("gl_Position")) q.vertex = s; else q.fragment = s; }
    public void bindAttribute(int p, int i, String n) { programs.get(p).bound.put(n, i); }
    public void link(int p) {
        Program q = programs.get(p); String v = sources.get(q.vertex), f = sources.get(q.fragment); Shaders.Made made = shaders.make(v, f); q.shader = made.shader(); q.names = made.names(); q.uniforms = new float[Math.max(1, q.names.uniformRoom)]; q.units = new int[Math.max(1, q.names.samplers.size())];
        int next = 0; for (String a : q.names.attributes.keySet()) { while (!q.bound.containsKey(a)) { if (!q.bound.containsValue(next)) q.bound.put(a, next); next++; } }
    }
    /** a place has the number of its entry; 1000 and more are samplers */
    public int uniformLocation(int p, String n) {
        Program q = programs.get(p); int i = 0; if (n.endsWith("]")) { i = Integer.parseInt(n.substring(n.indexOf('[') + 1, n.length() - 1)); n = n.substring(0, n.indexOf('[')); }
        Glsl.Place s = q.names.samplers.get(n); if (s != null) return 1000 + s.at(); Glsl.Place u = q.names.uniforms.get(n); return u == null ? -1 : u.at() + i * switch (u.type()) { case "vec2" -> 2; case "vec3" -> 3; case "vec4", "mat2" -> 4; case "mat3" -> 9; case "mat4" -> 16; default -> 1; };
    }
    public void use(int p) { program = programs.get(p); }
    public void uniform(int at, float... x) { if (at < 0 || program == null) return; if (at >= 1000) { program.units[at - 1000] = (int) x[0]; return; } System.arraycopy(x, 0, program.uniforms, at, Math.min(x.length, program.uniforms.length - at)); }

    // ---- buffers and pictures
    public void bindBuffer(int target, int b) { if (target == 0x8892) array = b; else elements = b; }
    public int bound(int what) { return what == 0x8894 ? array : elements; }
    public void bufferData(int target, byte[] b) { buffers.put(target == 0x8892 ? array : elements, b); }
    public void attribute(int i, int size, int type, boolean norm, int stride, int offset) { Attribute a = attributes[i]; a.buffer = array; a.size = size; a.type = type; a.norm = norm; a.stride = stride == 0 ? size * (type == 0x1406 ? 4 : type == 0x1401 || type == 0x1400 ? 1 : 2) : stride; a.offset = offset; }
    public void attribute(int i, boolean on) { attributes[i].on = on; }
    public void activeTexture(int t) { unit = t - 0x84c0; }
    public void bindTexture(int target, int t) { Texture x = t == 0 ? null : textures.computeIfAbsent(t, k -> new Texture()); if (target == 0x8513) cubes[unit] = x; else flat[unit] = x; }
    private Texture bound(int target, boolean side) { return target == 0x0de1 ? flat[unit] : cubes[unit]; }
    public void parameter(int target, int name, int x) { Texture t = bound(target, false); if (t == null) return; if (name == 0x2802) t.wrapS = x; else if (name == 0x2803) t.wrapT = x; else if (name == 0x2800) t.filter = x; }
    public void image(int target, int level, int format, int w, int h, int type, byte[] m, int at) {
        Texture t = bound(target, true); if (t == null || level > 0) return; int s = target == 0x0de1 ? 0 : target - 0x8515; if (t.sides[s] != null && shared.containsValue(t)) t.sides[s] = null; t.size(s, w, h); t.opaque = format == 0x1907 || format == 0x1909; int[] p = t.sides[s]; if (at == 0) { Arrays.fill(p, t.opaque ? 0xff000000 : 0); return; }
        part(t, s, 0, 0, w, h, format, type, m, at);
    }
    public void part(int target, int x, int y, int w, int h, int format, int type, byte[] m, int at) { Texture t = bound(target, true); if (t != null) part(t, target == 0x0de1 ? 0 : target - 0x8515, x, y, w, h, format, type, m, at); }
    private void part(Texture t, int s, int x0, int y0, int w, int h, int format, int type, byte[] m, int at) {
        int n = switch (format) { case 0x1908 -> 4; case 0x1907 -> 3; case 0x190a -> 2; case 0x1906, 0x1909 -> 1; default -> { unknown("picture format " + Integer.toHexString(format)); yield 4; } }; if (type != 0x1401) { n = 2; }
        int line = w * n + 3 & ~3; int[] p = t.sides[s];      // every line begins at a multiple of 4
        for (int y = 0; y < h; y++) for (int x = 0, q = at + y * line, o = (y0 + y) * t.w + x0; x < w; x++, q += n, o++) {
            int a = m[q] & 255;
            if (type == 0x8363) { int c = a | (m[q + 1] & 255) << 8; p[o] = (c >>> 11) * 255 / 31 | (c >>> 5 & 63) * 255 / 63 << 8 | (c & 31) * 255 / 31 << 16 | 0xff000000; }
            else if (type == 0x8033) { int c = a | (m[q + 1] & 255) << 8; p[o] = (c >>> 12) * 17 | (c >>> 8 & 15) * 17 << 8 | (c >>> 4 & 15) * 17 << 16 | (c & 15) * 17 << 24; }
            else p[o] = switch (format) { case 0x1908 -> a | (m[q + 1] & 255) << 8 | (m[q + 2] & 255) << 16 | m[q + 3] << 24; case 0x1907 -> a | (m[q + 1] & 255) << 8 | (m[q + 2] & 255) << 16 | 0xff000000; case 0x190a -> a * 0x010101 | m[q + 1] << 24; case 0x1906 -> a << 24; default -> a * 0x010101 | 0xff000000; };
        }
    }
    public void compressed(int target, int level, int format, int w, int h, byte[] m, int at) { Texture t = bound(target, true); if (t == null || level > 0) return; int s = target == 0x0de1 ? 0 : target - 0x8515; t.size(s, w, h); t.opaque = true; if (format == 0x8d64) t.etc1(s, m, at); else unknown("compressed format " + Integer.toHexString(format)); }
    /** a picture from elsewhere as a texture; 0xAARRGGBB, upper line first */
    public synchronized void picture(int name, int w, int h, int[] argb) { Texture t = textures.computeIfAbsent(name, k -> new Texture()); t.size(0, w, h); t.wrapS = t.wrapT = 0x812f; t.opaque = false; int[] p = t.sides[0]; for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) { int c = argb == null ? 0 : argb[y * w + x]; p[(h - 1 - y) * w + x] = c & 0xff00ff00 | c >>> 16 & 255 | (c & 255) << 16; } }
    public void delete(int kind, int n) { switch (kind) { case 0 -> buffers.remove(n); case 1 -> textures.remove(n); case 2 -> frames.remove(n); case 3 -> stores.remove(n); case 4 -> programs.remove(n); default -> sources.remove(n); } }

    // ---- where to draw
    public void bindFrame(int f) { frame = f; }
    public void bindStore(int r) { store = r; }
    public void storeSize(int w, int h) { stores.put(store, new int[]{w, h}); }
    public void frameTexture(int t) { Frame f = frames.computeIfAbsent(frame, k -> new Frame()); f.color = textures.get(t); }
    public void frameStore(int kind, int r) { int[] s = stores.get(r); Frame f = frames.computeIfAbsent(frame, k -> new Frame()); if (s != null && kind == 0x8d00) f.depth = new float[s[0] * s[1]]; }
    private Target target() { if (frame == 0) return screen; Frame f = frames.get(frame); if (f == null || f.color == null || f.color.sides[0] == null) return null; Target t = new Target(); t.w = f.color.w; t.h = f.color.h; t.color = f.color.sides[0]; t.depth = f.depth != null && f.depth.length == t.w * t.h ? f.depth : null; return t; }
    public void enable(int what, boolean on) { switch (what) { case 0x0be2 -> blend = on; case 0x0b44 -> cull = on; case 0x0b71 -> depthTest = on; case 0x0c11 -> scissor = on; case 0x80a0, 0x0bd0 -> { } default -> { if (on) unknown("switch " + Integer.toHexString(what)); } } }
    public void blend(int s, int d) { source = s; goal = d; }
    public void mask(boolean r, boolean g, boolean b, boolean a) { mask = (r ? 0xff : 0) | (g ? 0xff00 : 0) | (b ? 0xff0000 : 0) | (a ? 0xff000000 : 0); }
    public void depth(int function) { depthIs = function; } public void depth(boolean write) { depthWrite = write; } public void face(int f) { face = f; }
    public void viewport(int x, int y, int w, int h) { vx = x; vy = y; vw = w; vh = h; } public void scissor(int x, int y, int w, int h) { sx = x; sy = y; sw = w; sh = h; }
    public void clearColor(float r, float g, float b, float a) { clear[0] = r; clear[1] = g; clear[2] = b; clear[3] = a; } public void clearDepth(float d) { clearDepth = d; }
    public void clear(int what) {
        Target t = target(); if (t == null) return; int x0 = scissor ? Math.max(0, sx) : 0, y0 = scissor ? Math.max(0, sy) : 0, x1 = scissor ? Math.min(t.w, sx + sw) : t.w, y1 = scissor ? Math.min(t.h, sy + sh) : t.h, c = pack(clear); if (x1 <= x0) return;
        for (int y = y0; y < y1; y++) { if ((what & 0x4000) != 0) { if (mask == -1) Arrays.fill(t.color, y * t.w + x0, y * t.w + x1, c); else for (int i = y * t.w + x0; i < y * t.w + x1; i++) t.color[i] = t.color[i] & ~mask | c & mask; } if ((what & 0x100) != 0 && t.depth != null) Arrays.fill(t.depth, y * t.w + x0, y * t.w + x1, clearDepth); }
    }
    private static int part(float x) { return x <= 0 ? 0 : x >= 1 ? 255 : (int) (x * 255 + 0.5f); }
    private static int pack(float[] c) { return part(c[0]) | part(c[1]) << 8 | part(c[2]) << 16 | part(c[3]) << 24; }

    public void read(int x0, int y0, int w, int h, byte[] m, int at) { Target t = target(); for (int y = 0; y < h; y++) for (int x = 0; x < w; x++, at += 4) { int c = t != null && x0 + x < t.w && y0 + y < t.h ? t.color[(y0 + y) * t.w + x0 + x] : 0; m[at] = (byte) c; m[at + 1] = (byte) (c >> 8); m[at + 2] = (byte) (c >> 16); m[at + 3] = (byte) (c >> 24); } }
    /** the finished picture, made smaller or larger to w x h, upper line first, as 0xAARRGGBB */
    public synchronized void shown(int from, int lines, int w, int h, int[] to) {
        int[][] across = shares(from, w), down = shares(lines, h); int[] color = screen.color;
        crew.run(h, y -> {
            int[] dy = down[y]; for (int x = 0; x < w; x++) { int[] dx = across[x]; long r = 0, g = 0, b = 0; for (int j = 1; j < dy.length; j++) { int o = (lines - 1 - (dy[0] + j - 1)) * MAX_W + dx[0] - 1; for (int i = 1; i < dx.length; i++) { int c = color[o + i], k = dy[j] * dx[i]; r += (long) k * (c & 255); g += (long) k * (c >>> 8 & 255); b += (long) k * (c >>> 16 & 255); } } to[y * w + x] = 0xff000000 | (int) (r >> 24) << 16 | (int) (g >> 24) << 8 | (int) (b >> 24); }
        });
    }
    /** for each new point the first old one it covers and the share of each, together 4096 */
    private static int[][] shares(int from, int to) {
        int[][] r = new int[to][]; for (int x = 0; x < to; x++) { double a = (double) x * from / to, b = (double) (x + 1) * from / to; int first = (int) a, last = Math.min(from - 1, (int) Math.ceil(b) - 1); last = Math.max(first, last); r[x] = new int[last - first + 2]; r[x][0] = first; int left = 4096; for (int i = first; i < last; i++) { int k = (int) Math.round(4096 * (Math.min(b, i + 1) - Math.max(a, i)) / (b - a)); r[x][i - first + 1] = k; left -= k; } r[x][last - first + 1] = left; } return r;
    }

    // ---- triangles
    private static float number(byte[] b, int at, int type, boolean norm) {
        switch (type) {
            case 0x1406: return at + 4 > b.length ? 0 : Float.intBitsToFloat(b[at] & 255 | (b[at + 1] & 255) << 8 | (b[at + 2] & 255) << 16 | b[at + 3] << 24);
            case 0x8d61: if (at + 2 > b.length) return 0; return Float.float16ToFloat((short) (b[at] & 255 | b[at + 1] << 8));
            case 0x1401: return at >= b.length ? 0 : (b[at] & 255) / (norm ? 255f : 1); case 0x1400: return at >= b.length ? 0 : norm ? Math.max(-1, b[at] / 127f) : b[at];
            default: if (at + 2 > b.length) return 0; short s = (short) (b[at] & 255 | b[at + 1] << 8); return type == 0x1403 ? (s & 0xffff) / (norm ? 65535f : 1) : norm ? Math.max(-1, s / 32767f) : s;
        }
    }

    /** a triangle on the screen: its corners in 1/16 of a point and everything that changes evenly over it */
    private static final class Tri { long x0, y0, x1, y1, x2, y2; int minX, maxX, minY, maxY; /** start, step to the right, step up; for depth, 1/w and each varying/w */ float[] k; boolean turned; }

    public void draw(int mode, int count, int offset) {
        Target t = target(); Program p = program; byte[] ib = buffers.get(elements); if (t == null || p == null || p.shader == null || ib == null || mode != 4) { if (mode != 4) unknown("drawing mode " + mode); return; }
        int[] index = new int[count]; int most = 0; for (int i = 0; i < count; i++) { int q = offset + 2 * i; index[i] = ib[q] & 255 | (ib[q + 1] & 255) << 8; most = Math.max(most, index[i]); } final int top = most;
        int room = 4 + p.names.varyingRoom; boolean[] used = new boolean[top + 1]; for (int i : index) used[i] = true; float[][] done = new float[top + 1][];
        int na = p.names.attributes.size(); Attribute[] from = new Attribute[na]; byte[][] bytes = new byte[na][]; int nn = 0; for (String name : p.names.attributes.keySet()) { from[nn] = attributes[p.bound.get(name)]; bytes[nn] = buffers.get(from[nn].buffer); nn++; }
        IntConsumer part = k -> { float[] a = new float[4 * Math.max(1, na)]; for (int i = k * 256; i < Math.min(top + 1, k * 256 + 256); i++) if (used[i]) {
            for (int e = 0; e < na; e++) { Attribute x = from[e]; byte[] b = bytes[e]; int o = 4 * e; a[o] = a[o + 1] = a[o + 2] = 0; a[o + 3] = 1; if (x.on && b != null) for (int j = 0; j < x.size; j++) a[o + j] = number(b, x.offset + i * x.stride + j * (x.type == 0x1406 ? 4 : x.type == 0x1401 || x.type == 0x1400 ? 1 : 2), x.type, x.norm); }
            p.shader.vertex(p.uniforms, a, done[i] = new float[room]); } };
        int packs = top / 256 + 1; if (packs < 3) for (int k = 0; k < packs; k++) part.accept(k); else crew.run(packs, part);
        List<Tri> tris = new ArrayList<>(); long area = 0;
        for (int i = 0; i + 2 < count; i += 3) { float[] u = done[index[i]], v = done[index[i + 1]], w = done[index[i + 2]]; boolean in = u[2] >= -u[3] && v[2] >= -v[3] && w[2] >= -w[3] && u[3] > 1e-6f && v[3] > 1e-6f && w[3] > 1e-6f; if (in) area += tri(u, v, w, t, tris); else area += clip(u, v, w, t, tris); }
        if (tris.isEmpty()) return; Texture[] tex = new Texture[Math.max(1, p.units.length)]; int j = 0; for (Glsl.Place s : p.names.samplers.values()) { Texture x = s.type().equals("samplerCube") ? cubes[p.units[s.at()]] : flat[p.units[s.at()]]; tex[s.at()] = x == null ? none : x; }
        int lo = Integer.MAX_VALUE, hi = 0; for (Tri q : tris) { lo = Math.min(lo, q.minY); hi = Math.max(hi, q.maxY); } int parts = area < 3000 ? 1 : Math.min(crew.size() * 4, hi - lo + 1); float[] un = p.uniforms.clone();
        if (parts == 1) { fill(p.shader, un, tex, t, tris, lo, hi, room - 4); return; }
        int rows = hi - lo + 1, lowest = lo; crew.run(parts, k -> fill(p.shader, un, tex, t, tris, lowest + (int) ((long) rows * k / parts), lowest + (int) ((long) rows * (k + 1) / parts) - 1, room - 4));
    }

    /** cuts off what lies behind the eye */
    private long clip(float[] a, float[] b, float[] c, Target t, List<Tri> tris) {
        float[][] in = {a, b, c}; List<float[]> o = new ArrayList<>(); float e = 1e-5f;
        for (int i = 0; i < 3; i++) { float[] p = in[i], q = in[(i + 1) % 3]; float dp = Math.min(p[2] + p[3], p[3] - e), dq = Math.min(q[2] + q[3], q[3] - e); if (dp >= 0) o.add(p); if (dp >= 0 != dq >= 0) { float k = dp / (dp - dq); float[] x = new float[p.length]; for (int j = 0; j < x.length; j++) x[j] = p[j] + k * (q[j] - p[j]); x[3] = Math.max(x[3], e); o.add(x); } }
        long area = 0; for (int i = 1; i + 1 < o.size(); i++) area += tri(o.get(0), o.get(i), o.get(i + 1), t, tris); return area;
    }

    private long tri(float[] a, float[] b, float[] c, Target t, List<Tri> tris) {
        double ia = 1.0 / a[3], ib = 1.0 / b[3], ic = 1.0 / c[3], ax = vx + (a[0] * ia + 1) * vw / 2, ay = vy + (a[1] * ia + 1) * vh / 2, bx = vx + (b[0] * ib + 1) * vw / 2, by = vy + (b[1] * ib + 1) * vh / 2, cx = vx + (c[0] * ic + 1) * vw / 2, cy = vy + (c[1] * ic + 1) * vh / 2;
        if (!(Math.abs(ax) < 1e7 && Math.abs(ay) < 1e7 && Math.abs(bx) < 1e7 && Math.abs(by) < 1e7 && Math.abs(cx) < 1e7 && Math.abs(cy) < 1e7)) return 0;
        Tri q = new Tri(); q.x0 = Math.round(ax * 16); q.y0 = Math.round(ay * 16); q.x1 = Math.round(bx * 16); q.y1 = Math.round(by * 16); q.x2 = Math.round(cx * 16); q.y2 = Math.round(cy * 16);
        long s = (q.x1 - q.x0) * (q.y2 - q.y0) - (q.x2 - q.x0) * (q.y1 - q.y0); if (s == 0) return 0; boolean front = s > 0; if (cull && (face == 0x408 || (face == 0x405) != front)) return 0;
        if (!front) { long h = q.x1; q.x1 = q.x2; q.x2 = h; h = q.y1; q.y1 = q.y2; q.y2 = h; }
        int x0 = Math.max(vx, scissor ? sx : 0), y0 = Math.max(vy, scissor ? sy : 0), x1 = Math.min(t.w, Math.min(vx + vw, scissor ? sx + sw : t.w)) - 1, y1 = Math.min(t.h, Math.min(vy + vh, scissor ? sy + sh : t.h)) - 1;
        q.minX = (int) Math.max(Math.max(0, x0), Math.min(q.x0, Math.min(q.x1, q.x2)) >> 4); q.maxX = (int) Math.min(x1, Math.max(q.x0, Math.max(q.x1, q.x2)) >> 4); q.minY = (int) Math.max(Math.max(0, y0), Math.min(q.y0, Math.min(q.y1, q.y2)) >> 4); q.maxY = (int) Math.min(y1, Math.max(q.y0, Math.max(q.y1, q.y2)) >> 4); if (q.minX > q.maxX || q.minY > q.maxY) return 0;
        // planes over the exact corners, measured from the middle of the point 0, 0
        double dx1 = bx - ax, dy1 = by - ay, dx2 = cx - ax, dy2 = cy - ay, det = dx1 * dy2 - dx2 * dy1; if (Math.abs(det) < 1e-9) return 0; int n = a.length - 4; q.k = new float[3 * (n + 2)];
        for (int i = 0; i < n + 2; i++) { double fa = i == 0 ? (a[2] * ia + 1) / 2 : i == 1 ? ia : a[i + 2] * ia, fb = i == 0 ? (b[2] * ib + 1) / 2 : i == 1 ? ib : b[i + 2] * ib, fc = i == 0 ? (c[2] * ic + 1) / 2 : i == 1 ? ic : c[i + 2] * ic, gx = ((fb - fa) * dy2 - (fc - fa) * dy1) / det, gy = ((fc - fa) * dx1 - (fb - fa) * dx2) / det; q.k[3 * i] = (float) (fa + (q.minX + 0.5 - ax) * gx + (q.minY + 0.5 - ay) * gy); q.k[3 * i + 1] = (float) gx; q.k[3 * i + 2] = (float) gy; }
        tris.add(q); return (long) (q.maxX - q.minX + 1) * (q.maxY - q.minY + 1);
    }

    private void fill(Shader shader, float[] u, Texture[] tex, Target t, List<Tri> tris, int from, int to, int n) {
        float[] v = new float[Math.max(1, n)], c = new float[4], f = new float[4]; boolean zt = depthTest && t.depth != null, zw = zt && depthWrite, always = mask == -1; int zf = depthIs;
        for (Tri q : tris) {
            int y0 = Math.max(q.minY, from), y1 = Math.min(q.maxY, to); if (y0 > y1) continue; long ax = q.y0 - q.y1, ay = q.x1 - q.x0, bx = q.y1 - q.y2, by = q.x2 - q.x1, cx = q.y2 - q.y0, cy = q.x0 - q.x2;
            // a point on an edge belongs to only one of two neighbours
            long ba = ax > 0 || ax == 0 && ay < 0 ? 0 : -1, bb = bx > 0 || bx == 0 && by < 0 ? 0 : -1, bc = cx > 0 || cx == 0 && cy < 0 ? 0 : -1; float[] k = q.k;
            for (int y = y0; y <= y1; y++) {
                long py = y * 16L + 8, px = q.minX * 16L + 8, ea = ax * (px - q.x0) + ay * (py - q.y0) + ba, eb = bx * (px - q.x1) + by * (py - q.y1) + bb, ec = cx * (px - q.x2) + cy * (py - q.y2) + bc; float down = y - q.minY, z = k[0] + down * k[2], iw = k[3] + down * k[5];
                // the points of this line that lie inside all three edges
                long first = Math.max(0, Math.max(begin(ea, ax), Math.max(begin(eb, bx), begin(ec, cx)))), last = Math.min(q.maxX - q.minX, Math.min(end(ea, ax), Math.min(end(eb, bx), end(ec, cx))));
                for (int i = (int) first, x = q.minX + i, o = y * t.w + x; i <= last; i++, x++, o++) {
                    float d = z + i * k[1];
                    if (zt) { float e = t.depth[o]; if (d < 0 || d > 1 || !switch (zf) { case 0x201 -> d < e; case 0x203 -> d <= e; case 0x204 -> d > e; case 0x206 -> d >= e; case 0x202 -> d == e; case 0x205 -> d != e; case 0x200 -> false; default -> true; }) continue; }
                    float w = 1 / (iw + i * k[4]); for (int j = 0, m = 6; j < n; j++, m += 3) v[j] = (k[m] + i * k[m + 1] + down * k[m + 2]) * w;
                    c[0] = c[1] = c[2] = 0; c[3] = 1; if (!shader.fragment(u, tex, v, x + 0.5f, y + 0.5f, c, f)) continue; if (zw) t.depth[o] = d;
                    if (blend) { int b = t.color[o]; float sa = unit(c[3]), s = factor(source, sa), g = factor(goal, sa) * (1 / 255f); c[0] = unit(c[0]) * s + (b & 255) * g; c[1] = unit(c[1]) * s + (b >>> 8 & 255) * g; c[2] = unit(c[2]) * s + (b >>> 16 & 255) * g; c[3] = sa * s + (b >>> 24) * g; }
                    int p = pack(c); t.color[o] = always ? p : t.color[o] & ~mask | p & mask;
                }
            }
        }
    }
    /** an edge has the value e at the first point and grows by 16 * a with each further one: where it becomes 0 or more, and up to where it stays so */
    private static long begin(long e, long a) { return a > 0 ? e >= 0 ? 0 : (-e + 16 * a - 1) / (16 * a) : a == 0 && e < 0 ? Integer.MAX_VALUE : 0; }
    private static long end(long e, long a) { return a < 0 ? e < 0 ? -1 : e / (-16 * a) : a == 0 && e < 0 ? -1 : Integer.MAX_VALUE; }
    private static float unit(float x) { return x < 0 ? 0 : x > 1 ? 1 : x; }
    private float factor(int k, float a) { return switch (k) { case 0 -> 0; case 1 -> 1; case 0x302 -> a; case 0x303 -> 1 - a; default -> { unknown("blending " + Integer.toHexString(k)); yield 1; } }; }
}
