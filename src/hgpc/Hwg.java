package hgpc;

import java.awt.*;
import java.awt.font.*;
import java.awt.geom.*;
import java.awt.image.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import javax.imageio.ImageIO;

/** Java2D replacement for the car's native "hybrid" graphics library (fi.hybrid.hwg / a2dg / commons).
 *  Every static method NAME_method here stands in for the native method "method" of class NAME; first argument = handle. */
@SuppressWarnings("unused")
public class Hwg {
    // ---- class ids as the Java side expects them: (library << 14) | type
    static final int HWG = 3 << 14, A2D = 4 << 14;
    static final int DISPLAY = 1, SURFACE = 2, CONTEXT = 3, BITMAP = 5, COMPOSITE = 6, TEXT = 7, FONT = 8, QUEUE = 9, BATCH = 10, MESH = 11, LFONT = 12;

    static class Obj { int h; }
    static class Surface extends Obj { int id; BufferedImage back = img(W, H), front = img(W, H); boolean fresh = true; }
    static class Drw extends Obj { int x, y, px, py, shadowColor = 0xff000000, fade0, fade1; float sx = 1, sy = 1, rot, op = 1, shInt = 1, shX, shY; boolean shadow, fade; }
    static class Bmp extends Drw { BufferedImage img; int fmt, flags, mod = -1; int tw, th, tx, ty; boolean tile, mirror; float m0, m1; int mdir; BufferedImage tinted; int tintKey; }
    static class Comp extends Drw { int w, hh, mod = -1; Bmp mask; boolean group; final ArrayList<Entry> kids = new ArrayList<>(); }
    record Entry(Drw d, int depth) { }
    static class Txt extends Drw { Fnt font; String s = "", shown = ""; int color = -1, max = 4096; }
    static class Fnt extends Obj { Font f; int asc, desc, size, style; String name; FontMetrics m; final ArrayList<Font> extra = new ArrayList<>(); final ArrayList<int[]> links = new ArrayList<>(); }
    static class MeshO extends Drw { String file; }
    static class PathO extends Obj { final Path2D.Float p = new Path2D.Float(); byte[] sg = {}; float[] cd = {}; int segs, coords; boolean immutable; float cx, cy; }
    static class PaintO extends Obj { int type, color = 0xff000000, spread; float[] off = {}; int[] col = {}; float[] vec = {0, 0, 1, 0}, rad = {0, 0, 0, 0, 1}; XfO xf; }
    static class XfO extends Obj { AffineTransform t = new AffineTransform(); }
    static class G2 extends Obj { Bmp target; PaintO fill, stroke; float width = 1, miter = 4, phase; int cap = 5888, join = 6144, rule = 6400, quality = 4610; float[] dash = {}; int[] clip; XfO xf; }

    /** turns a unit path into a PC path; the emulator sets it */
    public static java.util.function.UnaryOperator<String> path = p -> p;
    public static int W = 800, H = 480;
    public static final Map<String, Integer> missing = new TreeMap<>(), used = new TreeMap<>();
    public static volatile Runnable onSwap; public static volatile BufferedImage screen;
    static final Map<Integer, Obj> tab = new ConcurrentHashMap<>();
    static int next = 0x1000; static int[] cmd = new int[1024]; static int cmdN;
    static Surface cur; static int clearColor; static Comp lastRoot;
    static final FontRenderContext FRC = new FontRenderContext(null, true, true);
    static final Graphics2D MG = img(4, 4).createGraphics(); static { hints(MG); }

    static BufferedImage img(int w, int h) { return new BufferedImage(Math.max(1, w), Math.max(1, h), BufferedImage.TYPE_INT_ARGB_PRE); }
    static void hints(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON); g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON); g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
    }
    @SuppressWarnings("unchecked") static <T extends Obj> T o(int h) { T t = (T) tab.get(h); if (t == null && h != 0) throw new IllegalStateException("hgpc: unknown handle " + h); return t; }
    static synchronized void push(int... a) { if (cmdN + a.length > cmd.length) cmd = Arrays.copyOf(cmd, cmd.length * 2); for (int x : a) cmd[cmdN++] = x; }
    static int reg(Obj o, int cls) { o.h = next++; tab.put(o.h, o); push(1 | cls << 4, o.h); return o.h; }
    static void ref(int a, int b) { push(2, a, b); }
    static void unref(int a, int b) { push(3, a, b); }
    public static void miss(String n) { if (missing.merge(n, 1, Integer::sum) == 1) System.out.println("[hgpc] not implemented: " + n); }

    // ================================================== commons
    public static boolean HGContext_getVersion(int a, int[] v) { return true; }
    public static int HGContext_create() { return 0x7000001; }
    public static synchronized int HGContext_fetchCmds(int c, int[] buf, int off, int len) { int n = Math.min(len, cmdN); System.arraycopy(cmd, 0, buf, off, n); System.arraycopy(cmd, n, cmd, 0, cmdN - n); cmdN -= n; return n; }
    /** the way the library reports an error: a note in the command queue, then the kind and the text on request; 256 is a file error (IOException) */
    private static String fault = ""; static int failFile(String what) { fault = what; push(0); return 0; }
    public static int HGContext_getExceptionType(int h) { return 256; }
    public static int HGContext_getExceptionMessageSize(int h) { return fault.getBytes(StandardCharsets.UTF_8).length; }
    public static boolean HGContext_getExceptionMessage(int h, byte[] to) { byte[] b = fault.getBytes(StandardCharsets.UTF_8); System.arraycopy(b, 0, to, 0, Math.min(b.length, to.length)); return true; }
    public static int HGContext_getExceptionDetails(int h) { return 0; }
    public static void NativeProxy_doFinalize(int h) { }
    public static void Resource_dispose(int h) { if (tab.remove(h) != null) push(5, h); }

    // ================================================== platform
    /** ascent and descent per em as the font's OS/2 table gives them; the car's line height is 1.0 em, not Java's 1.22 */
    static final Map<String, float[]> typo = new HashMap<>();
    static float[] typo(File f) throws IOException { java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(java.nio.file.Files.readAllBytes(f.toPath())); int os = 0, hd = 0; for (int i = 0; i < b.getShort(4); i++) { int t = b.getInt(12 + 16 * i), at = b.getInt(20 + 16 * i); if (t == 0x4f532f32) os = at; if (t == 0x68656164) hd = at; } float em = b.getShort(hd + 18); return new float[]{b.getShort(os + 68) / em, -b.getShort(os + 70) / em}; }
    static final Map<String, Font> fontFiles = new LinkedHashMap<>(); static Surface surf;
    public static void Platform_addFontPath(int l, String p, int c) { File[] fs = new File(path.apply(p)).listFiles((d, n) -> n.toLowerCase().endsWith(".ttf")); if (fs == null) return;
        for (File f : fs) try { Font t = Font.createFont(Font.TRUETYPE_FONT, f); typo.put(t.getFontName(), typo(f)); fontFiles.put(f.getName().toLowerCase(), t); fontFiles.putIfAbsent(t.getFamily().toLowerCase(), t); fontFiles.putIfAbsent(t.getFontName().toLowerCase(), t); } catch (Exception e) { System.out.println("[hgpc] font " + f + ": " + e); } }
    public static void Platform_checkLibraryVersion(int c, String v) { }
    public static int Platform_createPathList(int c) { return 1; }
    public static int Platform_create(int c, int l, int f) { return reg(new Obj(), HWG); }
    /** the surfaces by the number the display program knows them by; the menus draw on a second one for the page turn in the 3D picture */
    private static final Map<Integer, Surface> surfaces = new java.util.concurrent.ConcurrentHashMap<>();
    public static final int BOOK = 36;
    /** the finished picture of a surface, 800 x 480, 0xAARRGGBB with the colors already multiplied by alpha; null if there is none */
    public static int[] surface(int id) { Surface s = surfaces.get(id); return s == null ? null : s.front.getRaster().getDataBuffer() instanceof DataBufferInt d ? d.getData().clone() : null; }
    public static int Platform_getDisplay(int p, int id) { return reg(new Obj(), HWG | DISPLAY); }
    public static void Platform_deinitDisplays(int p) { }
    public static int Platform_getLoadQueue(int p) { return reg(new Obj(), HWG | QUEUE); }
    public static int Platform_createContext(int p, int d) { return reg(new Obj(), HWG | CONTEXT); }
    public static int Platform_createWindowSurface(int p, int d, int id) { Surface s = new Surface(); s.id = id; surfaces.put(id, s); return reg(s, HWG | SURFACE); }
    public static void Platform_makeCurrent(int p, int c, int s) { if (s != 0) cur = o(s); }
    public static void Platform_swapBuffers(int p, int s) { Surface f = o(s); BufferedImage t = f.front; f.front = f.back; f.back = t; f.fresh = true; if (f.id == BOOK) return; screen = f.front; Runnable r = onSwap; if (r != null) r.run(); }
    public static void Platform_swapBuffersAndClear(int p, int s) { Platform_swapBuffers(p, s); }
    public static int SurfaceImpl_getWidth(int h) { return W; }
    public static int SurfaceImpl_getHeight(int h) { return H; }
    public static void SurfaceImpl_enableBoundingBoxes(int h, int n) { }
    public static void SurfaceImpl_disableBoundingBoxes(int h, int n) { }
    public static void SurfaceImpl_setBoundingBoxes(int h, int[] b) { }

    // ================================================== context
    public static void ContextImpl_initBitmapPool(int c, int a, int b, int d, int e, int f, int g) { }
    public static void ContextImpl_printPoolStats(int c) { }
    public static boolean ContextImpl_checkIsCurrent(int c) { return true; }
    public static int ContextImpl_allocatedVidMem(int c) { return 1 << 20; }
    public static void ContextImpl_enableDebugBitmapPools(int c, boolean b) { }
    public static void ContextImpl_enableDebugFonts(int c, boolean b) { }
    public static void ContextImpl_setOffscreenContainers(int c, int a, int b) { }
    public static void ContextImpl_setGlyphCachePageSize(int c, int a, int b) { }
    public static void ContextImpl_createStyleDBPathList(int c) { }
    public static void ContextImpl_addStyleDBPath(int c, String s) { }
    public static int ContextImpl_createComposite(int c, int w, int h) { Comp k = new Comp(); k.w = w; k.hh = h; return reg(k, HWG | COMPOSITE); }
    static int bmp(BufferedImage i, int fmt, int flags) { Bmp b = new Bmp(); b.img = i; b.fmt = fmt; b.flags = flags; return reg(b, HWG | BITMAP); }
    public static int ContextImpl_createEmptyBitmap(int c, int fmt, int w, int h, int flags) { return bmp(img(w, h), fmt, flags); }
    public static int ContextImpl_createUninitializedBitmap(int c, int w, int h) { return bmp(img(w, h), 1, 1); }
    public static int ContextImpl_createBitmapFromFile(int c, int fmt, String f, int flags) { try { return bmp(conv(ImageIO.read(new File(path.apply(f))), fmt), fmt, flags); } catch (Exception e) { System.out.println("[hgpc] image " + f + ": " + e); return failFile("cannot load " + f); } }
    static byte[] stream = new byte[0]; static int streamN;
    /** the Java side feeds an InputStream in blocks before createBitmapFromStream */
    public static boolean Bitmap_processImageStream(int c, byte[] b, int n) { if (n > 0) { stream = Arrays.copyOf(stream, Math.max(stream.length, streamN + n)); System.arraycopy(b, 0, stream, streamN, n); streamN += n; } return true; }
    public static int ContextImpl_createBitmapFromStream(int c, int fmt, int flags) { try { return bmp(conv(ImageIO.read(new ByteArrayInputStream(stream, 0, streamN)), fmt), fmt, flags); } catch (Exception e) { System.out.println("[hgpc] image stream: " + e); return bmp(img(1, 1), fmt, flags); } finally { streamN = 0; } }
    public static int ContextImpl_createBitmapFromDrawable(int c, int fmt, int d, int flags) { Drw s = o(d); int w = W, h = H; if (s instanceof Comp k) { w = k.w; h = k.hh; } else if (s instanceof Bmp b) { w = b.img.getWidth(); h = b.img.getHeight(); }
        BufferedImage i = img(w, h); Graphics2D g = i.createGraphics(); hints(g); g.translate(-s.x, -s.y); paint(g, s, 1); g.dispose(); return bmp(i, fmt, flags); }
    /** An ALPHA bitmap is a stencil: white with the picture's alpha (or its grey level when it has no alpha). */
    static BufferedImage conv(BufferedImage s, int fmt) {
        if (s == null) throw new IllegalArgumentException("unreadable image"); int w = s.getWidth(), h = s.getHeight(); BufferedImage r = img(w, h);
        if (fmt == 3) { boolean al = s.getColorModel().hasAlpha(); int[] row = new int[w]; for (int y = 0; y < h; y++) { s.getRGB(0, y, w, 1, row, 0, w); for (int x = 0; x < w; x++) row[x] = (al ? row[x] >>> 24 : s.getRaster().getSample(x, y, 0) & 255) << 24 | 0xffffff; r.setRGB(0, y, w, 1, row, 0, w); } return r; }
        if (s.getRaster().getNumBands() <= 2 && s.getColorModel() instanceof ComponentColorModel) {        // grey PNG: take samples as they are (ImageIO would apply a linear-grey curve)
            Raster q = s.getRaster(); boolean al = q.getNumBands() == 2; for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) { int v = q.getSample(x, y, 0) & 255, a = al ? q.getSample(x, y, 1) & 255 : 255; r.setRGB(x, y, a << 24 | v << 16 | v << 8 | v); } return r; }
        Graphics2D g = r.createGraphics(); g.drawImage(s, 0, 0, null); g.dispose(); return r;
    }
    public static int ContextImpl_createTextElementString(int c, int f, String s, int color, int max) { Txt t = new Txt(); t.font = o(f); t.color = color; t.max = max; text(t, s); int h = reg(t, HWG | TEXT); ref(h, f); return h; }
    public static int ContextImpl_createTextElementArray(int c, int f, char[] s, int off, int len, int color) { return ContextImpl_createTextElementString(c, f, new String(s, off, len), color, 4096); }
    public static int ContextImpl_createMesh(int c, String f) { MeshO m = new MeshO(); m.file = f; return reg(m, HWG | MESH); }
    public static void ContextImpl_clear(int c, int color) { clearColor = color; if (cur != null) wipe(cur); }
    static void wipe(Surface s) { Graphics2D g = s.back.createGraphics(); g.setComposite(AlphaComposite.Src); g.setColor(new Color(clearColor, true)); g.fillRect(0, 0, W, H); g.dispose(); s.fresh = false; }
    public static void ContextImpl_draw(int c, int d) { if (cur == null) return; if (cur.fresh) wipe(cur); Drw x = o(d); if (x instanceof Comp k && k.w > 1) lastRoot = k; Graphics2D g = cur.back.createGraphics(); hints(g); paint(g, x, 1); g.dispose(); }
    public static void ContextImpl_readPixels(int c, int[] p) { cur.back.getRGB(0, 0, W, Math.min(H, p.length / W), p, 0, W); }

    // ================================================== painting
    static void paint(Graphics2D g0, Drw d, float alpha) { paint(g0, d, alpha, -1); }
    private static int mul(int a, int b) { if (a == -1) return b; if (b == -1) return a; int r = 0; for (int s = 24; s >= 0; s -= 8) r |= ((a >>> s & 255) * (b >>> s & 255) + 127) / 255 << s; return r; }
    /** mod: the color of the groups around it. As in the car's library it reaches the pictures in a group, but not the texts (seen on 2026-12-29 with the library itself, engine/) */
    static void paint(Graphics2D g0, Drw d, float alpha, int mod) {
        float a = alpha * d.op; if (a <= 0.002f) return;
        Graphics2D g = (Graphics2D) g0.create();
        try {
            g.translate(d.x, d.y);
            if (d.rot != 0) g.rotate(Math.toRadians(d.rot), d.px, d.py);
            if (d.sx != 1 || d.sy != 1) { if (d.sx == 0 || d.sy == 0) return; g.scale(d.sx, d.sy); }
            if (d instanceof Bmp b) paintBmp(g, b, a, mod);
            else if (d instanceof Txt t) { if (t.shown.isEmpty()) return; g.setComposite(AlphaComposite.SrcOver.derive(Math.min(1, a))); g.setColor(new Color(t.color, true)); draw(g, t.font, t.shown); }
            else if (d instanceof Comp k) {
                int m = mul(mod, k.mod); boolean off = k.mask != null || k.group && a < 0.998f;
                if (!off) { g.clipRect(0, 0, k.w, k.hh); for (Entry e : k.kids.toArray(new Entry[0])) paint(g, e.d, a, m); return; }
                BufferedImage t = img(k.w, k.hh); Graphics2D q = t.createGraphics(); hints(q); for (Entry e : k.kids.toArray(new Entry[0])) paint(q, e.d, 1, m);
                if (k.mask != null) { BufferedImage u = img(k.w, k.hh); Graphics2D v = u.createGraphics(); hints(v); paint(v, k.mask, 1); v.dispose(); q.setComposite(AlphaComposite.DstIn); q.setTransform(new AffineTransform()); q.drawImage(u, 0, 0, null); }
                q.dispose();
                g.setComposite(AlphaComposite.SrcOver.derive(Math.min(1, a))); g.drawImage(t, 0, 0, null);
            }
        } finally { g.dispose(); }
    }
    static void paintBmp(Graphics2D g, Bmp b, float a, int mod) {
        int c = mul(b.mod, mod); BufferedImage i = b.img; if (c != -1 || b.fmt == 3) { if (b.tinted == null || b.tintKey != c) { b.tinted = tint(b.fmt == 3 ? stencil(i) : i, c); b.tintKey = c; } i = b.tinted; }
        g.setComposite(AlphaComposite.SrcOver.derive(Math.min(1, a)));
        if (b.tile && b.tw > 0 && b.th > 0) { g.clipRect(0, 0, b.tw, b.th); int w = i.getWidth(), h = i.getHeight(); for (int y = Math.floorMod(b.ty, h) - h; y < b.th; y += h) for (int x = Math.floorMod(b.tx, w) - w; x < b.tw; x += w) g.drawImage(i, x, y, null); return; }
        g.drawImage(i, 0, 0, null);
        if (b.mirror) { int w = i.getWidth(), h = i.getHeight(); BufferedImage m = img(w, h); Graphics2D q = m.createGraphics(); q.drawImage(i, 0, h, w, -h, null); q.setComposite(AlphaComposite.DstIn); q.setPaint(new GradientPaint(0, 0, new Color(1, 1, 1, Math.clamp(b.m0, 0f, 1f)), 0, h, new Color(1, 1, 1, Math.clamp(b.m1, 0f, 1f)))); q.fillRect(0, 0, w, h); q.dispose(); g.drawImage(m, 0, h + b.mdir, null); }
    }
    /** an ALPHA picture that was drawn in black and white: black is see-through, white is solid */
    static BufferedImage stencil(BufferedImage s) { int w = s.getWidth(), h = s.getHeight(); BufferedImage r = img(w, h); int[] p = s.getRGB(0, 0, w, h, null, 0, w); for (int i = 0; i < p.length; i++) p[i] = (p[i] >>> 24) * (p[i] >> 8 & 255) / 255 << 24 | 0xffffff; r.setRGB(0, 0, w, h, p, 0, w); return r; }
    static BufferedImage tint(BufferedImage s, int c) { int w = s.getWidth(), h = s.getHeight(); BufferedImage r = img(w, h); int ca = c >>> 24, cr = c >> 16 & 255, cg = c >> 8 & 255, cb = c & 255; int[] p = s.getRGB(0, 0, w, h, null, 0, w);
        for (int i = 0; i < p.length; i++) { int x = p[i]; p[i] = (x >>> 24) * ca / 255 << 24 | (x >> 16 & 255) * cr / 255 << 16 | (x >> 8 & 255) * cg / 255 << 8 | (x & 255) * cb / 255; } r.setRGB(0, 0, w, h, p, 0, w); return r; }

    // ================================================== drawables
    public static void Drawable_setPosition(int h, int x, int y) { Drw d = o(h); d.x = x; d.y = y; }
    public static void Drawable_getPosition(int h, int[] p) { Drw d = o(h); p[0] = d.x; p[1] = d.y; }
    public static void Drawable_setScale(int h, float x, float y) { Drw d = o(h); d.sx = x; d.sy = y; }
    public static void Drawable_getScale(int h, float[] p) { Drw d = o(h); p[0] = d.sx; p[1] = d.sy; }
    public static void Drawable_setRotation(int h, float a, int x, int y) { Drw d = o(h); d.rot = a; d.px = x; d.py = y; }
    public static float Drawable_getRotationParams(int h, int[] p) { Drw d = o(h); p[0] = d.px; p[1] = d.py; return d.rot; }
    public static void Drawable_setOpacity(int h, float a) { Drw d = o(h); d.op = a; }
    public static float Drawable_getOpacity(int h) { Drw d = o(h); return d.op; }
    public static void Drawable_setShadowIntensity(int h, float a) { Drw d = o(h); d.shInt = a; }
    public static float Drawable_getShadowIntensity(int h) { Drw d = o(h); return d.shInt; }
    public static void Drawable_setShadowColor(int h, int c) { Drw d = o(h); d.shadowColor = c; }
    public static int Drawable_getShadowColor(int h) { Drw d = o(h); return d.shadowColor; }
    public static void Drawable_enableShadow(int h, boolean b) { Drw d = o(h); d.shadow = b; if (b) miss("shadow drawing"); }
    public static void Drawable_setShadowOffset(int h, float x, float y) { Drw d = o(h); d.shX = x; d.shY = y; }
    public static void Drawable_setFadeOutRamp(int h, int a, int b) { Drw d = o(h); d.fade0 = a; d.fade1 = b; }
    public static void Drawable_enableFade(int h, boolean b) { Drw d = o(h); d.fade = b; if (b) miss("fade-out ramp"); }

    public static int Composite_getWidth(int h) { Comp k = o(h); return k.w; }
    public static int Composite_getHeight(int h) { Comp k = o(h); return k.hh; }
    public static boolean Composite_addDrawable(int h, int d, int depth) { Comp k = o(h); Drw x = o(d); for (Entry e : k.kids) if (e.d == x) { if (e.depth == depth) return false; if (Boolean.getBoolean("hgpc.log")) System.out.println("[hgpc] depth change " + e.depth + " -> " + depth + (x instanceof Txt t ? " \"" + t.shown + "\"" : "")); k.kids.remove(e); break; } int i = k.kids.size(); while (i > 0 && k.kids.get(i - 1).depth < depth) i--; /* larger depth = further back */ k.kids.add(i, new Entry(x, depth)); ref(h, d); return true; }
    public static boolean Composite_removeDrawable(int h, int d) { Comp k = o(h); Obj x = tab.get(d); boolean r = k.kids.removeIf(e -> e.d == x); if (r) unref(h, d); return r; }
    public static void Composite_clearDrawables(int h) { Comp k = o(h); for (Entry e : k.kids) unref(h, e.d.h); k.kids.clear(); }
    public static int Composite_getNumDrawables(int h) { Comp k = o(h); return k.kids.size(); }
    public static void Composite_getDrawableHandles(int h, int[] r) { Comp k = o(h); for (int i = 0; i < r.length && i < k.kids.size(); i++) r[i] = k.kids.get(i).d.h; }
    public static void Composite_setMask(int h, int b) { Comp k = o(h); k.mask = b == 0 ? null : o(b); if (b != 0) ref(h, b); }
    public static void Composite_setModulateColor(int h, int c) { Comp k = o(h); k.mod = c; }
    public static int Composite_getModulateColor(int h) { Comp k = o(h); return k.mod; }
    public static void Composite_setGroupOpacityModeEnabled(int h, boolean b) { Comp k = o(h); k.group = b; }
    public static boolean Composite_isGroupOpacityModeEnabled(int h) { Comp k = o(h); return k.group; }

    public static boolean Bitmap_isMutable(int h) { Bmp b = o(h); return (b.flags & 1) != 0; }
    public static int Bitmap_getFormat(int h) { Bmp b = o(h); return b.fmt; }
    public static int Bitmap_getWidth(int h) { Bmp b = o(h); return b.img.getWidth(); }
    public static int Bitmap_getHeight(int h) { Bmp b = o(h); return b.img.getHeight(); }
    public static void Bitmap_setModulateColor(int h, int c) { Bmp b = o(h); b.mod = c; }
    public static int Bitmap_getModulateColor(int h) { Bmp b = o(h); return b.mod; }
    public static boolean Bitmap_setTextureBuffer(int h, int[] p) { Bmp b = o(h); int w = b.img.getWidth(); b.img.setRGB(0, 0, w, Math.min(b.img.getHeight(), p.length / w), p, 0, w); b.tinted = null; return true; }
    public static boolean Bitmap_getTextureBuffer(int h, int[] p) { Bmp b = o(h); int w = b.img.getWidth(); b.img.getRGB(0, 0, w, Math.min(b.img.getHeight(), p.length / w), p, 0, w); return true; }
    public static void Bitmap_initTiling(int h, int w, int hh, int m) { Bmp b = o(h); b.tile = true; b.tw = w; b.th = hh; }
    public static void Bitmap_setTiling(int h, int x, int y) { Bmp b = o(h); b.tx = x; b.ty = y; }
    public static void Bitmap_enableMirror(int h, boolean e) { Bmp b = o(h); b.mirror = e; }
    public static void Bitmap_setMirror(int h, int d, float a, float z) { Bmp b = o(h); b.mdir = d; b.m0 = a; b.m1 = z; }
    static void blur(Bmp b, int r) { if (r < 1) return; int n = Math.min(r, 32) * 2 + 1; float[] k = new float[n]; double s = 0; for (int i = 0; i < n; i++) { double t = (i - n / 2) / (r / 2.0 + .5); s += k[i] = (float) Math.exp(-t * t / 2); } for (int i = 0; i < n; i++) k[i] /= (float) s;
        b.img = new ConvolveOp(new Kernel(1, n, k), ConvolveOp.EDGE_NO_OP, null).filter(new ConvolveOp(new Kernel(n, 1, k), ConvolveOp.EDGE_NO_OP, null).filter(b.img, null), null); b.tinted = null; }
    public static void Bitmap_blur(int h, int r) { blur(o(h), r); }
    public static void Bitmap_gaussianBlur(int h, int r) { blur(o(h), r); }

    // ================================================== fonts and text
    static Font face(String n) { if (fontFiles.isEmpty()) return new Font(Font.SANS_SERIF, Font.PLAIN, 1); String k = n == null ? "" : n.toLowerCase(); Font f = fontFiles.get(k); if (f != null) return f; f = fontFiles.get(k + ".ttf"); if (f != null) return f;
        for (var e : fontFiles.entrySet()) if (e.getKey().replaceAll("[ _-]", "").startsWith(k.replaceAll("[ _-]", ""))) return e.getValue(); System.out.println("[hgpc] font not found: " + n + " in " + fontFiles.keySet()); return fontFiles.values().iterator().next(); }
    static void setup(Fnt f, String n, int style, int size, int res) { float px = res > 0 ? size * res / 72f : size; f.name = n; f.style = style; f.size = size; f.f = face(n).deriveFont(px); measure(f); }
    static void measure(Fnt f) { f.m = MG.getFontMetrics(f.f); float[] t = typo.get(f.f.getFontName()); f.asc = t == null ? f.m.getAscent() : Math.round(t[0] * f.f.getSize2D()); f.desc = t == null ? f.m.getDescent() : Math.round(t[1] * f.f.getSize2D()); }
    public static int ContextImpl_createFont(int c, String n, int style, int size, int rx, int ry, float sx, float sy, boolean b) { Fnt f = new Fnt(); setup(f, n, style, size, ry); return reg(f, HWG | FONT); }
    public static int ContextImpl_createLinkedFont(int c, int size, int rx, int ry) { Fnt f = new Fnt(); setup(f, "", 0, size, ry); f.name = null; return reg(f, HWG | LFONT); }
    public static int LinkedFont_loadFont(int h, String n, int style, int k) { Fnt f = o(h); f.extra.add(face(n).deriveFont(f.f.getSize2D())); return f.extra.size() - 1; }
    public static int LinkedFont_defaultFont(int h, int i) { Fnt f = o(h); f.f = f.extra.get(i); measure(f); return 0; }
    public static int LinkedFont_linkMultipleScripts(int h, int i, int[] s) { return 0; }
    public static int LinkedFont_linkUnicodeRanges(int h, int i, int[] a, int[] b) { Fnt f = o(h); for (int k = 0; k < a.length; k++) f.links.add(new int[]{a[k], b[k], i}); return 0; }
    /** glyphs the font lacks fall back to a linked font, then to the PC's */
    static TextLayout layout(Fnt f, String s) { java.text.AttributedString a = new java.text.AttributedString(s); a.addAttribute(TextAttribute.FONT, f.f);
        for (int i = 0; i < s.length(); i++) if (!f.f.canDisplay(s.charAt(i))) { Font u = null; for (Font e : f.extra) if (e.canDisplay(s.charAt(i))) { u = e; break; } a.addAttribute(TextAttribute.FONT, u != null ? u : new Font(Font.SANS_SERIF, Font.PLAIN, 1).deriveFont(f.f.getSize2D()), i, i + 1); }
        return new TextLayout(a.getIterator(), FRC); }
    static float adv(Fnt f, String s) { return s == null || s.isEmpty() ? 0 : f.f.canDisplayUpTo(s) < 0 ? (float) f.f.getStringBounds(s, FRC).getWidth() : layout(f, s).getAdvance(); }
    static void draw(Graphics2D g, Fnt f, String s) { if (f.f.canDisplayUpTo(s) < 0) { g.setFont(f.f); g.drawString(s, 0, 0); } else layout(f, s).draw(g, 0, 0); }
    static int wid(Fnt f, String s) { return (int) Math.ceil(adv(f, s) - 0.01f); }
    static void text(Txt t, String s) { t.s = s == null ? "" : s; t.shown = t.s; if (t.max > 0 && t.max < 4096 && wid(t.font, t.s) > t.max) { int n = t.s.length(); while (n > 0 && wid(t.font, t.s.substring(0, n).stripTrailing() + "\u2026") > t.max) n--; t.shown = n == 0 ? "" : t.s.substring(0, n).stripTrailing() + "\u2026"; } }
    public static int Font_getSize(int h) { Fnt f = o(h); return f.size; }
    public static int Font_getFamilyName(int h, char[] c) { Fnt f = o(h); String s = String.valueOf(f.name); int n = Math.min(c.length, s.length()); s.getChars(0, n, c, 0); return n; }
    public static int Font_getStyle(int h) { Fnt f = o(h); return f.style; }
    public static int Font_charWidth(int h, char c) { return wid(o(h), String.valueOf(c)); }
    public static int Font_charsWidth(int h, char[] c, int a, int n) { return wid(o(h), new String(c, a, n)); }
    public static int Font_charHeight(int h, char c) { Fnt f = o(h); return (int) Math.ceil(f.f.createGlyphVector(FRC, new char[]{c}).getVisualBounds().getHeight()); }
    public static int Font_stringWidth(int h, String s) { return wid(o(h), s); }
    public static int Font_getAscent(int h) { Fnt f = o(h); return f.asc; }
    public static int Font_getDescent(int h) { Fnt f = o(h); return f.desc; }
    public static int Font_getHeight(int h) { Fnt f = o(h); return f.asc + f.desc; }
    public static int Font_getLeading(int h) { Fnt f = o(h); return f.m.getLeading(); }
    public static int Font_getMaxAscent(int h) { Fnt f = o(h); return f.m.getMaxAscent(); }
    public static int Font_getMaxDescent(int h) { Fnt f = o(h); return f.m.getMaxDescent(); }
    public static int Font_getMaxAdvance(int h) { Fnt f = o(h); return f.m.getMaxAdvance(); }
    public static boolean Font_switchFontEngine(int h, boolean b) { return true; }
    public static boolean Font_determineBidiLevels(int h, String s, int[] r, boolean b, int d) { java.text.Bidi q = new java.text.Bidi(s, b ? d : java.text.Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT); for (int i = 0; i < r.length; i++) r[i] = q.getLevelAt(i); return true; }
    public static void TextElement_setFont(int h, int f) { Txt t = o(h); t.font = o(f); text(t, t.s); ref(h, f); }
    public static int TextElement_getFont(int h) { Txt t = o(h); return t.font.h; }
    public static void TextElement_setStringFromString(int h, String s, int max) { Txt t = o(h); t.max = max; text(t, s); }
    public static void TextElement_setStringFromArray(int h, char[] c, int a, int n) { Txt t = o(h); t.max = 4096; text(t, new String(c, a, n)); }
    public static void TextElement_setColor(int h, int c) { Txt t = o(h); t.color = c; }
    public static int TextElement_getColor(int h) { Txt t = o(h); return t.color; }
    public static void TextElement_setBaselinePos(int h, int x, int y) { Txt t = o(h); t.x = x; t.y = y; }
    public static int TextElement_getWidth(int h) { Txt t = o(h); return wid(t.font, t.shown); }
    public static int TextElement_getStringLength(int h) { Txt t = o(h); return t.shown.length(); }
    public static void TextElement_getWidthTo(int h, int[] a, int[] b) { Txt t = o(h); for (int i = 0; i < a.length && i < t.shown.length(); i++) { a[i] = wid(t.font, t.shown.substring(0, i)); b[i] = wid(t.font, t.shown.substring(0, i + 1)); } }

    // ================================================== a2dg: vector drawing into bitmaps
    static G2 g2;
    public static int Graphics2D_create(int c) { return reg(g2 = new G2(), A2D); }
    public static void Graphics2D_getIntProperties(int h, int[] p) { Arrays.fill(p, 2048); }
    public static void Graphics2D_makeCurrent(int h, boolean b) { }
    public static void Graphics2D_bindTarget(int h, int b) { G2 g = o(h); g.target = o(b); }
    public static void Graphics2D_releaseTarget(int h) { G2 g = o(h); if (g.target != null) g.target.tinted = null; g.target = null; }
    public static void Graphics2D_setPaint(int h, int p, int which) { G2 g = o(h); PaintO q = p == 0 ? null : o(p); if ((which & 1) != 0) g.stroke = q; if ((which & 2) != 0) g.fill = q; if (p != 0) ref(h, p); }
    public static int Graphics2D_getPaint(int h, int which) { G2 g = o(h); PaintO p = which == 1 ? g.stroke : g.fill; return p == null ? 0 : p.h; }
    public static void Graphics2D_setFillRule(int h, int v) { G2 g = o(h); g.rule = v; }
    public static int Graphics2D_getFillRule(int h) { G2 g = o(h); return g.rule; }
    public static void Graphics2D_setStrokeWidth(int h, float v) { G2 g = o(h); g.width = v; }
    public static float Graphics2D_getStrokeWidth(int h) { G2 g = o(h); return g.width; }
    public static void Graphics2D_setStrokeCapStyle(int h, int v) { G2 g = o(h); g.cap = v; }
    public static int Graphics2D_getStrokeCapStyle(int h) { G2 g = o(h); return g.cap; }
    public static void Graphics2D_setStrokeLineJoinStyle(int h, int v) { G2 g = o(h); g.join = v; }
    public static int Graphics2D_getStrokeLineJoinStyle(int h) { G2 g = o(h); return g.join; }
    public static void Graphics2D_setStrokeMiterLimit(int h, float v) { G2 g = o(h); g.miter = v; }
    public static float Graphics2D_getStrokeMiterLimit(int h) { G2 g = o(h); return g.miter; }
    public static void Graphics2D_setStrokeDashArray(int h, float[] v) { G2 g = o(h); g.dash = v == null ? new float[0] : v.clone(); }
    public static void Graphics2D_getStrokeDashArray(int h, float[] v) { G2 g = o(h); System.arraycopy(g.dash, 0, v, 0, Math.min(v.length, g.dash.length)); }
    public static int Graphics2D_getStrokeDashArrayLength(int h) { G2 g = o(h); return g.dash.length; }
    public static void Graphics2D_setStrokeDashPhase(int h, float v) { G2 g = o(h); g.phase = v; }
    public static float Graphics2D_getStrokeDashPhase(int h) { G2 g = o(h); return g.phase; }
    public static void Graphics2D_setRenderingQuality(int h, int v) { G2 g = o(h); g.quality = v; }
    public static int Graphics2D_getRenderingQuality(int h) { G2 g = o(h); return g.quality; }
    public static void Graphics2D_setClip(int h, int x, int y, int w, int hh) { G2 g = o(h); g.clip = new int[]{x, y, w, hh}; }
    public static void Graphics2D_getClip(int h, int[] r) { G2 g = o(h); int[] c = g.clip != null ? g.clip : new int[]{0, 0, g.target == null ? 0 : g.target.img.getWidth(), g.target == null ? 0 : g.target.img.getHeight()}; System.arraycopy(c, 0, r, 0, 4); }
    public static void Graphics2D_resetClip(int h) { G2 g = o(h); g.clip = null; }
    public static void Graphics2D_setTransform(int h, int t) { G2 g = o(h); g.xf = t == 0 ? null : o(t); if (t != 0) ref(h, t); }
    public static int Graphics2D_getTransform(int h) { G2 g = o(h); return g.xf == null ? 0 : g.xf.h; }
    static Graphics2D open(G2 g) { if (g.target == null) return null; g.target.tinted = null; Graphics2D q = g.target.img.createGraphics(); hints(q); if (g.clip != null) q.clipRect(g.clip[0], g.clip[1], g.clip[2], g.clip[3]); return q; }
    public static void Graphics2D_clear(int h, int c) { G2 g = o(h); Graphics2D q = open(g); if (q == null) return; q.setComposite(AlphaComposite.Src); q.setColor(new Color(c, true)); q.fillRect(0, 0, 9999, 9999); q.dispose(); }
    public static void Graphics2D_clearRect(int h, int x, int y, int w, int hh, int c) { G2 g = o(h); Graphics2D q = open(g); if (q == null) return; q.setComposite(AlphaComposite.Src); q.setColor(new Color(c, true)); q.fillRect(x, y, w, hh); q.dispose(); }
    public static void Graphics2D_drawPath(int h, int p, int mode) { PathO q = o(p); shape(o(h), q.p, mode); }
    public static void Graphics2D_drawRect(int h, int x, int y, int w, int hh, int mode) { shape(o(h), new Path2D.Float(new Rectangle(x, y, w, hh)), mode); }
    static void shape(G2 g, Path2D p, int mode) { Graphics2D q = open(g); if (q == null) return; if (g.xf != null) q.transform(g.xf.t); p.setWindingRule(g.rule == 6400 ? Path2D.WIND_EVEN_ODD : Path2D.WIND_NON_ZERO);
        if ((mode & 2) != 0 && g.fill != null) { q.setPaint(jp(g.fill)); q.fill(p); }
        if ((mode & 1) != 0 && g.stroke != null && g.width > 0) { q.setPaint(jp(g.stroke)); float[] d = g.dash.length > 0 ? g.dash : null; q.setStroke(new BasicStroke(g.width, g.cap - 5888, g.join == 6144 ? 0 : g.join == 6145 ? 1 : 2, Math.max(1, g.miter), d, g.phase)); q.draw(p); } q.dispose(); }
    static Paint jp(PaintO p) {
        if (p.type == 1 || p.off.length == 0) return new Color(p.color, true); int n = p.off.length; float[] f = new float[n]; Color[] c = new Color[n]; float last = -1;
        for (int i = 0; i < n; i++) { f[i] = Math.clamp(p.off[i], 0f, 1f); if (f[i] <= last) f[i] = Math.min(1, Math.nextUp(last)); last = f[i]; c[i] = new Color(p.col[i], true); }
        if (n < 2 || f[n - 1] <= f[0]) return c[n - 1]; AffineTransform t = p.xf == null ? new AffineTransform() : p.xf.t; var cyc = p.spread % 4 == 1 ? MultipleGradientPaint.CycleMethod.REPEAT : p.spread % 4 == 2 ? MultipleGradientPaint.CycleMethod.REFLECT : MultipleGradientPaint.CycleMethod.NO_CYCLE;
        if (p.type == 2) { if (p.vec[0] == p.vec[2] && p.vec[1] == p.vec[3]) return c[n - 1]; return new LinearGradientPaint(new Point2D.Float(p.vec[0], p.vec[1]), new Point2D.Float(p.vec[2], p.vec[3]), f, c, cyc, MultipleGradientPaint.ColorSpaceType.SRGB, t); }
        return p.rad[4] <= 0 ? c[n - 1] : new RadialGradientPaint(new Point2D.Float(p.rad[0], p.rad[1]), p.rad[4], new Point2D.Float(p.rad[2], p.rad[3]), f, c, cyc, MultipleGradientPaint.ColorSpaceType.SRGB, t); }
    public static int Paint_create(int c, int type) { PaintO p = new PaintO(); p.type = type; return reg(p, A2D | 1); }
    public static int Paint_getType(int h) { PaintO p = o(h); return p.type; }
    public static void SolidPaint_setColor(int h, int c) { PaintO p = o(h); p.color = c; }
    public static int SolidPaint_getColor(int h) { PaintO p = o(h); return p.color; }
    public static void GradientPaint_setStopList(int h, float[] f, int[] c) { PaintO p = o(h); p.off = f.clone(); p.col = c.clone(); }
    public static int GradientPaint_getNumStops(int h) { PaintO p = o(h); return p.off.length; }
    public static void GradientPaint_adjustStop(int h, int i, float f, int c) { PaintO p = o(h); p.off[i] = f; p.col[i] = c; }
    public static float GradientPaint_getStopOffset(int h, int i) { PaintO p = o(h); return p.off[i]; }
    public static int GradientPaint_getStopColor(int h, int i) { PaintO p = o(h); return p.col[i]; }
    public static void GradientPaint_setSpreadMethod(int h, int m) { PaintO p = o(h); p.spread = m; }
    public static int GradientPaint_getSpreadMethod(int h) { PaintO p = o(h); return p.spread; }
    public static void GradientPaint_setGradientTransform(int h, int t) { PaintO p = o(h); p.xf = t == 0 ? null : o(t); }
    public static int GradientPaint_getGradientTransform(int h) { PaintO p = o(h); return p.xf == null ? 0 : p.xf.h; }
    public static void LinearGradientPaint_setGradientVector(int h, float a, float b, float c, float d) { PaintO p = o(h); p.vec = new float[]{a, b, c, d}; }
    public static void LinearGradientPaint_getGradientVector(int h, float[] r) { PaintO p = o(h); System.arraycopy(p.vec, 0, r, 0, 4); }
    public static void RadialGradientPaint_setCenterPoint(int h, float x, float y) { PaintO p = o(h); p.rad[0] = x; p.rad[1] = y; }
    public static void RadialGradientPaint_setFocalPoint(int h, float x, float y) { PaintO p = o(h); p.rad[2] = x; p.rad[3] = y; }
    public static void RadialGradientPaint_setRadius(int h, float r) { PaintO p = o(h); p.rad[4] = r; }
    public static void RadialGradientPaint_getRadialParams(int h, float[] r) { PaintO p = o(h); System.arraycopy(p.rad, 0, r, 0, Math.min(5, r.length)); }
    public static void RadialGradientPaint_setRadialParams(int h, float[] r) { PaintO p = o(h); System.arraycopy(r, 0, p.rad, 0, Math.min(5, r.length)); }

    static AffineTransform mat(float[] m) { return m.length >= 9 ? new AffineTransform(m[0], m[1], m[3], m[4], m[6], m[7]) : new AffineTransform(m[0], m[1], m[2], m[3], m[4], m[5]); }
    public static int Transform_create(int c) { return reg(new XfO(), A2D | 2); }
    public static void Transform_set(int h, float[] m) { XfO t = o(h); t.t = mat(m); }
    public static void Transform_getMatrix(int h, float[] m) { XfO t = o(h); double[] d = new double[6]; t.t.getMatrix(d); if (m.length >= 9) { float[] r = {(float) d[0], (float) d[1], 0, (float) d[2], (float) d[3], 0, (float) d[4], (float) d[5], 1}; System.arraycopy(r, 0, m, 0, 9); } else for (int i = 0; i < 6; i++) m[i] = (float) d[i]; }
    public static void Transform_setIdentity(int h) { XfO t = o(h); t.t = new AffineTransform(); }
    public static boolean Transform_isIdentity(int h) { XfO t = o(h); return t.t.isIdentity(); }
    public static void Transform_preMultiply(int h, int b) { XfO t = o(h), u = o(b); t.t.preConcatenate(u.t); }
    public static void Transform_postMultiply(int h, int b) { XfO t = o(h), u = o(b); t.t.concatenate(u.t); }
    public static int Transform_multiply(int a, int b) { XfO t = o(a), u = o(b), r = new XfO(); r.t = new AffineTransform(t.t); r.t.concatenate(u.t); return reg(r, A2D | 2); }
    public static void Transform_postTranslate(int h, float x, float y) { XfO t = o(h); t.t.translate(x, y); }
    public static void Transform_postRotate(int h, float a) { XfO t = o(h); t.t.rotate(Math.toRadians(a)); }
    public static void Transform_postScale(int h, float x, float y) { XfO t = o(h); t.t.scale(x, y); }

    public static int Path_create(int s, int c, int ctx) { return reg(new PathO(), A2D | 3); }
    public static void Path_clear(int h) { PathO p = o(h); p.p.reset(); p.segs = p.coords = 0; p.sg = new byte[0]; p.cd = new float[0]; }
    public static int Path_getNumSegments(int h) { PathO p = o(h); return p.segs; }
    public static int Path_getNumCoordinates(int h) { PathO p = o(h); return p.coords; }
    public static void Path_setImmutable(int h) { PathO p = o(h); p.immutable = true; }
    public static boolean Path_isMutable(int h) { PathO p = o(h); return !p.immutable; }
    public static void Path_getBoundingBox(int h, float[] r) { PathO p = o(h); Rectangle2D b = p.p.getBounds2D(); r[0] = (float) b.getX(); r[1] = (float) b.getY(); r[2] = (float) b.getWidth(); r[3] = (float) b.getHeight(); }
    public static void Path_appendRectangle(int h, float x, float y, float w, float k) { PathO p = o(h); p.p.append(new Rectangle2D.Float(x, y, w, k), false); p.segs += 5; }
    public static void Path_appendRoundedRectangle(int h, float x, float y, float w, float k, float a, float b) { PathO p = o(h); p.p.append(new RoundRectangle2D.Float(x, y, w, k, a, b), false); p.segs += 10; }
    public static void Path_appendEllipse(int h, float x, float y, float w, float k) { PathO p = o(h); p.p.append(new Ellipse2D.Float(x - w / 2, y - k / 2, w, k), false); p.segs += 4; }
    public static void Path_appendLine(int h, float a, float b, float c, float d) { PathO p = o(h); p.p.moveTo(a, b); p.p.lineTo(c, d); p.segs += 2; }
    public static void Path_appendPolygon(int h, float[] f, boolean close) { PathO p = o(h); for (int i = 0; i + 1 < f.length; i += 2) if (i == 0) p.p.moveTo(f[0], f[1]); else p.p.lineTo(f[i], f[i + 1]); if (close) p.p.closePath(); p.segs += f.length / 2; }
    /** OpenVG style segment commands; bit 0 = relative */
    public static void Path_appendData(int h, byte[] seg, float[] c) { PathO q = o(h); int a = q.sg.length, b = q.cd.length; q.sg = Arrays.copyOf(q.sg, a + seg.length); System.arraycopy(seg, 0, q.sg, a, seg.length); q.cd = Arrays.copyOf(q.cd, b + c.length); System.arraycopy(c, 0, q.cd, b, c.length); segs(q, seg, c); }
    static final int[] ARGS = {0, 2, 2, 1, 1, 4, 6, 2, 4, 5, 5, 5, 5};
    /** overwrite the coordinates of n segments starting at segment i, as vgModifyPathCoords does */
    public static void Path_modifyData(int h, int i, int n, float[] c, int off) { PathO q = o(h); int at = 0, len = 0; for (int k = 0; k < i + n && k < q.sg.length; k++) if (k < i) at += ARGS[q.sg[k] >> 1]; else len += ARGS[q.sg[k] >> 1]; System.arraycopy(c, off, q.cd, at, Math.min(len, c.length - off)); q.p.reset(); q.segs = q.coords = 0; segs(q, q.sg, q.cd); }
    static ArrayList<double[]> flat(Shape s) { ArrayList<double[]> r = new ArrayList<>(); double[] c = new double[6]; double sx = 0, sy = 0; for (PathIterator i = s.getPathIterator(null, 0.05); !i.isDone(); i.next()) { int t = i.currentSegment(c); if (t == PathIterator.SEG_MOVETO) { sx = c[0]; sy = c[1]; r.add(new double[]{sx, sy, 1}); } else if (t == PathIterator.SEG_LINETO) r.add(new double[]{c[0], c[1], 0}); else r.add(new double[]{sx, sy, 0}); } return r; }
    public static float Path_getLength(int h) { PathO q = o(h); double n = 0; double[] l = null; for (double[] p : flat(q.p)) { if (l != null && p[2] == 0) n += Math.hypot(p[0] - l[0], p[1] - l[1]); l = p; } return (float) n; }
    public static void Path_getPointAndTangentOnPath(int h, float dist, float[] pt, float[] tan) { PathO q = o(h); double left = Math.max(0, dist); double[] l = null; double x = 0, y = 0, tx = 1, ty = 0;
        for (double[] p : flat(q.p)) { if (l != null && p[2] == 0) { double n = Math.hypot(p[0] - l[0], p[1] - l[1]); if (n > 0) { tx = (p[0] - l[0]) / n; ty = (p[1] - l[1]) / n; if (left <= n) { x = l[0] + tx * left; y = l[1] + ty * left; break; } left -= n; } } x = p[0]; y = p[1]; l = p; }
        if (pt != null) { pt[0] = (float) x; pt[1] = (float) y; } if (tan != null) { tan[0] = (float) tx; tan[1] = (float) ty; } }
    static void segs(PathO q, byte[] seg, float[] c) {
         Path2D.Float p = q.p; int i = 0; float x = 0, y = 0, sx = 0, sy = 0, lx = 0, ly = 0; Point2D cp = p.getCurrentPoint(); if (cp != null) { x = (float) cp.getX(); y = (float) cp.getY(); }
        for (byte b : seg) { boolean r = (b & 1) != 0; float ox = r ? x : 0, oy = r ? y : 0;
            switch (b & 0x1e) {
                case 0 -> { p.closePath(); x = sx; y = sy; lx = x; ly = y; }
                case 2 -> { x = c[i++] + ox; y = c[i++] + oy; p.moveTo(x, y); sx = lx = x; sy = ly = y; }
                case 4 -> { x = c[i++] + ox; y = c[i++] + oy; p.lineTo(x, y); lx = x; ly = y; }
                case 6 -> { x = c[i++] + ox; p.lineTo(x, y); lx = x; ly = y; }
                case 8 -> { y = c[i++] + oy; p.lineTo(x, y); lx = x; ly = y; }
                case 10 -> { lx = c[i++] + ox; ly = c[i++] + oy; x = c[i++] + ox; y = c[i++] + oy; p.quadTo(lx, ly, x, y); }
                case 12 -> { float a = c[i++] + ox, d = c[i++] + oy; lx = c[i++] + ox; ly = c[i++] + oy; x = c[i++] + ox; y = c[i++] + oy; p.curveTo(a, d, lx, ly, x, y); }
                case 14 -> { lx = 2 * x - lx; ly = 2 * y - ly; x = c[i++] + ox; y = c[i++] + oy; p.quadTo(lx, ly, x, y); }
                case 16 -> { float a = 2 * x - lx, d = 2 * y - ly; lx = c[i++] + ox; ly = c[i++] + oy; x = c[i++] + ox; y = c[i++] + oy; p.curveTo(a, d, lx, ly, x, y); }
                default -> { float rh = c[i++], rv = c[i++], ro = c[i++], ex = c[i++] + ox, ey = c[i++] + oy; int t = b & 0x1e; arc(p, x, y, rh, rv, ro, t == 22 || t == 24, t == 18 || t == 22, ex, ey); x = lx = ex; y = ly = ey; }
            } }
        q.segs += seg.length; q.coords += c.length;
    }
    static void arc(Path2D p, double x0, double y0, double rx, double ry, double deg, boolean large, boolean sweep, double x, double y) {
        rx = Math.abs(rx); ry = Math.abs(ry); if (rx == 0 || ry == 0) { p.lineTo(x, y); return; } double f = Math.toRadians(deg), cf = Math.cos(f), sf = Math.sin(f), dx = (x0 - x) / 2, dy = (y0 - y) / 2, x1 = cf * dx + sf * dy, y1 = -sf * dx + cf * dy, l = x1 * x1 / rx / rx + y1 * y1 / ry / ry; if (l > 1) { rx *= Math.sqrt(l); ry *= Math.sqrt(l); }
        double s = (large == sweep ? -1 : 1) * Math.sqrt(Math.max(0, (rx * rx * ry * ry - rx * rx * y1 * y1 - ry * ry * x1 * x1) / (rx * rx * y1 * y1 + ry * ry * x1 * x1))), cx1 = s * rx * y1 / ry, cy1 = -s * ry * x1 / rx, cx = cf * cx1 - sf * cy1 + (x0 + x) / 2, cy = sf * cx1 + cf * cy1 + (y0 + y) / 2;
        double a0 = Math.toDegrees(Math.atan2((y1 - cy1) / ry, (x1 - cx1) / rx)), da = Math.toDegrees(Math.atan2((-y1 - cy1) / ry, (-x1 - cx1) / rx)) - a0; if (!sweep && da > 0) da -= 360; else if (sweep && da < 0) da += 360;
        p.append(AffineTransform.getRotateInstance(f, cx, cy).createTransformedShape(new Arc2D.Double(cx - rx, cy - ry, 2 * rx, 2 * ry, -a0, -da, Arc2D.OPEN)), true);
    }

    /** write every bitmap of the scene to a folder */
    public static void bitmaps(String dir) throws IOException { new File(dir).mkdirs(); for (Obj x : tab.values()) if (x instanceof Bmp b) ImageIO.write(b.img, "png", new File(dir, b.h + "_f" + b.fmt + "_" + b.img.getWidth() + "x" + b.img.getHeight() + ".png")); }
    /** debugging aid: the scene Audi's code built */
    /** memory of all pictures that are loaded right now, in bytes, at four bytes a dot as the car's graphics chip keeps them */
    public static long pictures() { long n = 0; for (Obj o : tab.values()) if (o instanceof Bmp b && b.img != null) n += 4L * b.img.getWidth() * b.img.getHeight(); return n; }
    public static String dump(int max) { StringBuilder b = new StringBuilder(); if (lastRoot != null) dump(b, lastRoot, "", new int[]{max}); return b.toString(); }
    static void dump(StringBuilder b, Drw d, String in, int[] n) { if (n[0]-- <= 0) return; b.append(in).append(d.x).append(',').append(d.y).append(d.op != 1 ? " op=" + d.op : "").append(d.sx != 1 || d.sy != 1 ? " s=" + d.sx + "x" + d.sy : "");
        if (d instanceof Comp k) { b.append(" COMP ").append(k.w).append('x').append(k.hh).append(k.mask != null ? " masked" : "").append(" kids=").append(k.kids.size()).append('\n'); for (Entry e : k.kids) dump(b, e.d, in + "  [" + e.depth + "] ", n); }
        else if (d instanceof Bmp i) b.append(" BMP #").append(d.h).append(" ").append(i.img.getWidth()).append('x').append(i.img.getHeight()).append(" fmt=").append(i.fmt).append(i.mod != -1 ? " mod=" + Integer.toHexString(i.mod) : "").append('\n'); else if (d instanceof Txt t) b.append(" TXT \"").append(t.shown).append("\" ").append(t.font.f.getSize2D()).append("px #").append(Integer.toHexString(t.color)).append('\n'); else b.append(' ').append(d.getClass().getSimpleName()).append('\n'); }
}
