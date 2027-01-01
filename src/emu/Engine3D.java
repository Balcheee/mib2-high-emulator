package emu;

import emu.arm.Arm;
import emu.arm.Libc;
import emu.arm.Library;
import emu.gles.Calls;
import emu.gles.Gles;
import emu.gles.Shaders;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import java.io.InputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * Draws the 3D pictures with the unit's own 3D program, libMIB_High.so. It is ARM code: emu.arm runs it, emu.gles draws
 * what it wants drawn. This class does what the unit's display program does: it loads the library, asks it for one
 * picture after the other, and lends it the pictures of the menus for the page turn. The menus talk to the library as
 * in the car; FileIPC in src/sim hands their messages over here.
 */
public final class Engine3D {
    private static final String LIBRARY = "/mnt/app/eso/libMIB_High.so";
    private static final int W = 800, H = 480, MEMORY = 192 << 20, NEW = 1, PERIOD = 33;
    private static final LinkedBlockingQueue<byte[]> messages = new LinkedBlockingQueue<>();
    private static final PipedInputStream answers = new PipedInputStream(1 << 16);
    private static final PipedOutputStream out = new PipedOutputStream();
    private static boolean on, started;
    private static volatile BufferedImage picture;
    private static volatile long changed = Long.MIN_VALUE / 2;
    private static volatile String stopped;
    /** called when there is a new picture */
    public static volatile Runnable shown = () -> { };

    private byte[] message = {};
    private int at;
    private Library library;
    private Gles gles;

    private Engine3D() { }

    /** Switches the 3D pictures on, if they are wanted (-Demu.3d=true) and this firmware has the library. Before the menus start. */
    static boolean prepare() { on = Boolean.getBoolean("emu.3d") && Files.isRegularFile(Path.of(UnitPaths.map(LIBRARY))); return on; }
    static boolean on() { return on; }
    /** the newest picture, 800 x 480; null before the first one */
    static BufferedImage picture() { return picture; }
    /** when the newest picture came (System.nanoTime); while a page turns in the 3D picture, the menus take no keys */
    static long changed() { return changed; }
    /** why there are no pictures any more; null as long as all is well */
    static String stopped() { return stopped; }

    // ---- the connection to the menus: length, number and content of each message, in both directions
    public static synchronized void start() {
        if (started) return; started = true; try { out.connect(answers); } catch (IOException e) { throw new IllegalStateException(e); }
        Thread t = new Thread(null, () -> new Engine3D().run(), "3d", 1 << 26); t.setDaemon(true); t.start();
    }
    public static void toEngine(int id, byte[] content) { messages.add(ByteBuffer.allocate(8 + content.length).putInt(content.length).putInt(id).put(content).array()); }
    public static InputStream answers() { return answers; }

    private static void log(String s) { if (Boolean.getBoolean("emu.3d.time")) s = System.currentTimeMillis() % 1000000 + " " + s; if (Boolean.getBoolean("emu.3d.log") || s.contains("ERROR") || s.startsWith("graphics:")) System.out.println("[emu] 3D: " + s); }
    private static void fail(Throwable e) { StringBuilder b = new StringBuilder(e.toString()); for (Throwable q = e.getCause(); q != null; q = q.getCause()) b.append(", because: ").append(q); if (stopped == null) { stopped = b.toString(); Guard.fault("The 3D program stopped: " + b); } e.printStackTrace(System.out); }

    private void run() {
        try {
            load(); Arm a = library.cpu(); int render = library.symbols.get("piRender"), w = library.alloc(8), h = library.alloc(8); a.call(library.symbols.get("piInit"), display(a), library.alloc(64));
            long next = System.nanoTime();
            while (true) {
                if (a.call(render, w, h) == NEW) show(a.w(w), a.w(h));
                next = Math.max(next + PERIOD * 1_000_000L, System.nanoTime()); long left = (next - System.nanoTime()) / 1_000_000; if (left > 0) Thread.sleep(left);
            }
        } catch (Throwable e) { fail(e); }
    }

    private void show(int w, int h) { if (w <= 0 || h <= 0 || w > Gles.MAX_W || h > Gles.MAX_H) return; BufferedImage i = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB); gles.shown(w, h, W, H, ((DataBufferInt) i.getRaster().getDataBuffer()).getData()); picture = i; changed = System.nanoTime(); shown.run(); }

    private void load() throws IOException {
        Libc c = new Libc(n -> Path.of(UnitPaths.map(n)), Engine3D::log); c.failed = Engine3D::fail; Map<String, Arm.Host> f = c.f; gles = new Gles(new Shaders(Path.of("out/shaders")), Engine3D::log); Calls.into(f, gles, () -> library);
        for (String n : "eglGetProcAddress eglGetCurrentContext eglGetDisplay eglSwapBuffers".split(" ")) f.put(n, a -> a.r[0] = 0);
        // the library's own way to the menus leads through QNX; here it gets the same bytes from the queue
        f.put("ipcResourceManagerCreate", a -> { a.w(a.r[2], library.alloc(400)); a.r[0] = 0; }); f.put("ipcResourceManagerIsConnected", a -> a.r[0] = 1);
        f.put("ipcResourceManagerReadBytes", a -> { int n = a.r[1], to = a.r[2]; for (int i = 0; i < n; i++) { while (at == message.length) { message = messages.take(); at = 0; } a.m[to + i] = message[at++]; } a.r[0] = n; });
        f.put("ipcResourceManagerWriteBytes", a -> { out.write(a.m, a.r[2], a.r[1]); out.flush(); a.r[0] = a.r[1]; });
        library = new Library(Files.readAllBytes(Path.of(UnitPaths.map(LIBRARY))), MEMORY, f, c, !Boolean.getBoolean("emu.3d.slow"));      // slow: everything by the interpreter, to see whether a fault comes from the translation
        // it has every shader twice: compiled for the unit's graphics chip, marked with this name, and as text, which it takes when the name does not fit
        Arm a = library.cpu(); a.w(library.symbols.get("KZS_OPENGL_BINARY_NAME"), library.put("none"));
    }

    /** the functions of the display program that the library calls, as a table of addresses */
    private int display(Arm a) {
        int table = library.alloc(64); Arm.Host[] f = new Arm.Host[16];
        f[0] = q -> q.r[0] = gles.name();                                                                 // a place for a captured picture
        f[3] = q -> { gles.picture(q.r[0], W, H, hgpc.Hwg.surface(q.r[1])); q.r[0] = 0; };                // capture the picture of a surface
        f[6] = q -> { };                                                                                  // lend it as a texture: the place has the number of its texture
        for (int i = 0; i < f.length; i++) a.w(table + 4 * i, library.add(f[i] != null ? f[i] : q -> q.r[0] = 0)); return table;      // the rest: begin and end of pictures
    }
}
