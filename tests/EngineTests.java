package emu;

import emu.arm.Arm;
import emu.arm.Libc;
import emu.arm.Library;
import emu.gles.Gles;
import emu.gles.Shaders;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.Inflater;

/** Checks of what the 3D pictures rest on: the ARM processor, the shaders and the drawing. */
final class EngineTests {
    // ---- the processor

    /** the machine code of tests/arm-test.s */
    private static final String CODE =
        "f0432de90040a0e3015090e00540a4e08051b4e00160e5e0017050e00680c7e0e183d8e001408422024084420440846208408412010050e11040848220408492404084a2804084b2014c84c2024c84d2054024e02090b0e1" +
        "014b84224090b0e1094024e06190b0e109402420ff9001e2104984e0304984e0504924e0704924e0a14284e18044c4e1c191e0e1094024e0010010e107406402810030e101406440010070e103406422900105e0951025e0" +
        "950165e0906187e09081c9e0054024e0064084e0074024e0084084e0094024e09165a7e0074024e0c06147e1064084e0307155e7054024e0d052eae7d064a6e7054084e0064024e01142c9e71f4ad6e77050efe67064efe6" +
        "7178afe67180ffe67090bfe6054084e0864124e0074084e0084024e0094084e07044f4e6105f6fe1054084e0315fbfe6054024e0ef5e0be3ad5e4de3050024e0f083bde8f04f2de90020a0e30030a0e1044093e4035053e5" +
        "d26053e1b47053e1f28053e1e42182e0852222e0062082e0072022e0082082e0012043e5b42043e1011051e2f1ffff1af000b0e8f0002de9d880c0e0d8a0cde1f08160e10a2082e00b2022e0300090e9042082e0052022e0" +
        "0250a0e30541b0e7042082e0852000e7c00010e8062082e0072022e010d08de20200a0e1f08fbde8020050e31eff2fb130402de90040a0e1010040e2f9ffffeb0050a0e1020044e2f6ffffeb050080e03080bde8000080e0" +
        "ffffffea030080e21eff2fe110402de90140a0e10f0000e2ecffffeb000054e3f5ffff1b28304fe233ff2fe1010014e3f3ffff0b1080bde8071000e2040051e301f18f900c0000ea030000ea030000ea040000ea050000ea" +
        "050000ea640080e20a0080e21eff2fe14d0020e21eff2fe1000060e2050040e21eff2fe10000e0e11eff2fe1048b2ded100a00ee901a00ee102a01ee411af8eec12ab8ee202a70ee613a30eea23a60ee203a40eec33a42ee" +
        "604a20eee14a10ee024a10ee004afeeee00ab4ee10faf1ee004af0ce412af84ea43ac31ea03a739e400ab5ee10faf1ee400ab14ec05ab1eec45af0ee853a73eea48a25ee883a73ee030952e3412af88ec22af19ea23a73ee" +
        "e36abdeee56afcee101a16ee902a16ee900a13ee010020e0020080e0048bbdec1eff2fe110402de9068b2ded100b41ec312b43ec212b30ee613b30ee034b22ee214b00ee614b02ee425b20eee10bb4ee10faf1ee024b848e" +
        "444bb13ec56bb0eec66bb1ee064b34ee087bb7ee074b24eec4abb7eeca8ab7eec40bbdeec60bfcee448b38ee10d04de2028b8ded020a8dec0f009de8001a9dedc19bb8ee104a19ee10d08de2010020e0220680e0030020e0" +
        "040080e0101a1aee010020e0068bbdec1080bde8";
    private static final Map<String, int[]> PLACES = new LinkedHashMap<>(); static { int[][] p = {{0, 0x14c}, {0x14c, 0x1e0}, {0x1e0, 0x20c}, {0x20c, 0x214}, {0x214, 0x21c}, {0x21c, 0x248}, {0x248, 0x294}, {0x294, 0x33c}, {0x33c, 0x3dc}}; String[] n = {"whole", "memory", "fib", "twice", "plus", "calls", "table", "points", "doubles"}; for (int i = 0; i < n.length; i++) PLACES.put(n[i], p[i]); }

    /** a library file with this code in it and nothing else */
    static byte[] elf(byte[] code) {
        int n = PLACES.size(), syms = 0x200, names = 0x400, dyn = 0x600, text = 0x1000; ByteBuffer b = ByteBuffer.allocate(text + code.length).order(ByteOrder.LITTLE_ENDIAN); b.putInt(0, 0x464c457f).putInt(28, 52).putShort(44, (short) 2);
        int[][] parts = {{1, 0, 0, 0, b.capacity(), b.capacity() + 0x1000, 7, 0x1000}, {2, dyn, dyn, dyn, 64, 64, 6, 4}}; for (int i = 0; i < 2; i++) for (int k = 0; k < 8; k++) b.putInt(52 + 32 * i + 4 * k, parts[i][k]);
        int at = names + 1, i = 1; for (var e : PLACES.entrySet()) { byte[] s = e.getKey().getBytes(StandardCharsets.US_ASCII); b.put(at, s); b.putInt(syms + 16 * i, at - names).putInt(syms + 16 * i + 4, text + e.getValue()[0]).putInt(syms + 16 * i + 8, e.getValue()[1] - e.getValue()[0]).put(syms + 16 * i + 12, (byte) 0x12).putShort(syms + 16 * i + 14, (short) 1); at += s.length + 1; i++; }
        b.putInt(0x100, 1).putInt(0x104, n + 1); int[] d = {4, 0x100, 5, names, 6, syms, 0, 0}; for (int k = 0; k < d.length; k++) b.putInt(dyn + 4 * k, d[k]); b.put(text, code); return b.array();
    }

    private int seed;
    private int next() { seed = seed * 1103515245 + 12345; return seed ^ seed >>> 15; }

    /** the same numbers as the reference program had that ran on QEMU, which gave the results below */
    private static void processor(boolean translate) throws Throwable {
        Libc c = new Libc(s -> null, s -> { }); Library l = new Library(elf(java.util.HexFormat.of().parseHex(CODE)), 8 << 20, new HashMap<>(), c, translate); Arm a = l.cpu(); EngineTests r = new EngineTests(); Map<String, Integer> at = l.symbols; int h = 0;
        r.seed = 1; for (int i = 0; i < 20000; i++) { int x = r.next(), y = r.next(); if (i % 5 == 0) y = x; if (i % 7 == 0) x &= 255; h = h * 31 + a.call(at.get("whole"), x, y); } EmuTests.eq("6a6c4d2a", Integer.toHexString(h));
        h = 0; r.seed = 2; int m = l.alloc(160); for (int i = 0; i < 500; i++) { for (int k = 0; k < 40; k++) a.w(m + 4 * k, r.next()); h = h * 31 + a.call(at.get("memory"), m + 16, 20); for (int k = 0; k < 40; k++) h = h * 31 + a.w(m + 4 * k); } EmuTests.eq("31d31805", Integer.toHexString(h));
        h = 0; r.seed = 3; for (int i = 0; i < 300; i++) { int x = r.next(); h = h * 31 + a.call(at.get("calls"), x, r.next() & 3); } EmuTests.eq("f16dad8e", Integer.toHexString(h));
        h = 0; r.seed = 4; for (int i = 0; i < 300; i++) h = h * 31 + a.call(at.get("table"), r.next()); EmuTests.eq("5f534ba8", Integer.toHexString(h));
        h = 0; r.seed = 5; for (int i = 0; i < 20000; i++) { float x = (Integer.remainderUnsigned(r.next(), 200001) - 100000) / 97f, y = (Integer.remainderUnsigned(r.next(), 2001) - 1000) / 13f; if (i % 9 == 0) y = x; h = h * 31 + a.call(at.get("points"), Float.floatToRawIntBits(x), Float.floatToRawIntBits(y), Integer.remainderUnsigned(r.next(), 100000)); } EmuTests.eq("f791f20", Integer.toHexString(h));
        h = 0; r.seed = 6; for (int i = 0; i < 20000; i++) { double x = (Integer.remainderUnsigned(r.next(), 200001) - 100000) / 97.0, y = (Integer.remainderUnsigned(r.next(), 2001) - 1000) / 13.0; if (i % 9 == 0) y = x; long p = Double.doubleToRawLongBits(x), q = Double.doubleToRawLongBits(y); h = h * 31 + a.call(at.get("doubles"), (int) p, (int) (p >>> 32), (int) q, (int) (q >>> 32)); } EmuTests.eq("3bc6aeb5", Integer.toHexString(h));
    }
    static void arm() throws Throwable { processor(false); processor(true); }

    // ---- shaders and drawing

    private static final String PLAIN = "attribute vec3 place; attribute vec2 spot; uniform mat4 move; varying vec2 vSpot; void main() { vSpot = spot; gl_Position = move * vec4(place, 1.0); }";
    private static byte[] floats(float... x) { ByteBuffer b = ByteBuffer.allocate(4 * x.length).order(ByteOrder.LITTLE_ENDIAN); for (float f : x) b.putFloat(f); return b.array(); }
    private static byte[] shorts(int... x) { ByteBuffer b = ByteBuffer.allocate(2 * x.length).order(ByteOrder.LITTLE_ENDIAN); for (int i : x) b.putShort((short) i); return b.array(); }
    private static int program(Gles g, String vertex, String fragment) { int v = g.name(), f = g.name(), p = g.createProgram(); g.shaderSource(v, vertex); g.shaderSource(f, fragment); g.attach(p, v); g.attach(p, f); g.bindAttribute(p, 0, "place"); g.bindAttribute(p, 1, "spot"); g.link(p); g.use(p); int m = g.uniformLocation(p, "move"); g.uniform(m, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1); return p; }
    /** two triangles over a part of the picture, at a depth, with the spots 0, 0 to 1, 1 */
    private static void square(Gles g, float x0, float y0, float x1, float y1, float z) { int b = g.name(), e = g.name(); g.bindBuffer(0x8892, b); g.bufferData(0x8892, floats(x0, y0, z, 0, 0, x1, y0, z, 1, 0, x1, y1, z, 1, 1, x0, y1, z, 0, 1)); g.bindBuffer(0x8893, e); g.bufferData(0x8893, shorts(0, 1, 2, 0, 2, 3)); g.attribute(0, 3, 0x1406, false, 20, 0); g.attribute(1, 2, 0x1406, false, 20, 12); g.attribute(0, true); g.attribute(1, true); g.draw(4, 6, 0); }
    private static int[] shown(Gles g) { int[] p = new int[64 * 64]; g.shown(64, 64, 64, 64, p); return p; }
    private static String color(int[] p, int x, int y) { return String.format("%06x", p[y * 64 + x] & 0xffffff); }

    static void drawing() throws Throwable {
        Path cache = EmuTests.temp(); Gles g = new Gles(new Shaders(cache), s -> { throw new AssertionError(s); }); g.viewport(0, 0, 64, 64); g.clearColor(0, 0, 1, 1); g.clear(0x4100); EmuTests.eq("0000ff", color(shown(g), 5, 5));
        // a color, and exactly the points that belong to the square: the middle is not drawn twice where the triangles meet
        int p = program(g, PLAIN, "uniform mediump vec4 tint; void main() { gl_FragColor = tint; }"); g.uniform(g.uniformLocation(p, "tint"), 1, 0.5f, 0, 0.5f); g.enable(0x0be2, true); g.blend(1, 1); square(g, -0.5f, -0.5f, 0.5f, 0.5f, 0); int[] s = shown(g); EmuTests.eq("ff80ff", color(s, 32, 32)); EmuTests.eq("ff80ff", color(s, 20, 43)); int n = 0; for (int c : s) if ((c & 0xff0000) != 0) n++; EmuTests.eq(32 * 32, n); EmuTests.eq("ff80ff", color(s, 16, 16)); EmuTests.eq("0000ff", color(s, 15, 16)); EmuTests.eq("0000ff", color(s, 48, 47));
        // half see-through
        g.clear(0x4100); g.blend(0x302, 0x303); square(g, -1, -1, 1, 1, 0); EmuTests.eq("804080", color(shown(g), 9, 9));
        // what is nearer hides what is farther, in either order
        g.enable(0x0be2, false); g.enable(0x0b71, true); g.clear(0x4100); g.uniform(g.uniformLocation(p, "tint"), 1, 0, 0, 1); square(g, -1, -1, 1, 1, -0.5f); g.uniform(g.uniformLocation(p, "tint"), 0, 1, 0, 1); square(g, -1, -1, 1, 1, 0.5f); EmuTests.eq("ff0000", color(shown(g), 9, 9)); square(g, -1, -1, 1, 1, -0.7f); EmuTests.eq("00ff00", color(shown(g), 9, 9)); g.enable(0x0b71, false);
        // only the side that is turned away is left out
        g.enable(0x0b44, true); g.face(0x404); g.clear(0x4100); square(g, -1, -1, 1, 1, 0); EmuTests.eq("0000ff", color(shown(g), 9, 9)); g.face(0x405); square(g, -1, -1, 1, 1, 0); EmuTests.eq("00ff00", color(shown(g), 9, 9)); g.enable(0x0b44, false);
        // a picture: its first line is at the bottom; and the language: if, else, parts of vectors, calculations
        int t = g.name(); g.bindTexture(0x0de1, t); g.parameter(0x0de1, 0x2800, 0x2600); g.parameter(0x0de1, 0x2802, 0x812f); g.parameter(0x0de1, 0x2803, 0x812f); g.image(0x0de1, 0, 0x1908, 2, 2, 0x1401, new byte[]{0, 0, 0, 0, -1, 0, 0, -1, 0, -1, 0, -1, 0, 0, -1, -1, -1, -1, -1, -1}, 4);
        program(g, PLAIN, "uniform sampler2D picture; varying mediump vec2 vSpot; void main() { gl_FragColor = texture2D(picture, vSpot); }"); square(g, -1, -1, 1, 1, 0); s = shown(g); EmuTests.eq("ff0000 00ff00 0000ff ffffff", color(s, 9, 54) + " " + color(s, 54, 54) + " " + color(s, 9, 9) + " " + color(s, 54, 9));
        program(g, PLAIN, "varying mediump vec2 vSpot; void main() { precision mediump float; vec3 a = vec3(vSpot, 0.25); if (a.x > 0.5 && a.y < 0.5) discard; else if (a.y > 0.5) a.zx = a.xz; a.y = clamp(dot(a, vec3(2.0, 0.0, 0.0)), 0.0, 1.0); gl_FragColor.rgb = mix(a, vec3(1.0), step(0.9, vSpot.y)); gl_FragColor.a = 1.0; }");
        g.clear(0x4100); square(g, -1, -1, 1, 1, 0); s = shown(g); EmuTests.eq("0000ff", color(s, 50, 50)); EmuTests.eq("ffffff", color(s, 30, 2)); EmuTests.eq(String.format("%02x%02x40", Math.round(255 * 16.5 / 64), Math.round(255 * 33 / 64.0)), color(s, 16, 40)); EmuTests.eq(String.format("4080%02x", Math.round(255 * 16.5 / 64)), color(s, 16, 20));
        EmuTests.ok(EmuTests.countFiles(cache) == 3); new Gles(new Shaders(cache), x -> { }); EmuTests.fails(IllegalArgumentException.class, "unknown function", () -> program(g, PLAIN, "void main() { gl_FragColor = vec4(noise1(1.0)); }"));
    }

    // ---- the unit's own library; needs a firmware

    /** the library has known algorithms in it that Java has as well, so each can check the other */
    static void library() throws Throwable {
        Library[] l = {null}; Libc c = new Libc(s -> null, s -> { }); Map<String, Arm.Host> f = c.f; emu.gles.Calls.into(f, new Gles(new Shaders(EmuTests.temp()), s -> { }), () -> l[0]); l[0] = new Library(Files.readAllBytes(EmuTests.FW.resolve("mnt/app/eso/libMIB_High.so")), 64 << 20, f, c, true);
        Arm a = l[0].cpu(); byte[] text = UnpackTests.text(200_000).getBytes(StandardCharsets.US_ASCII); int in = l[0].alloc(text.length), out = l[0].alloc(text.length), size = l[0].alloc(4); System.arraycopy(text, 0, a.m, in, text.length); CRC32 crc = new CRC32(); crc.update(text); EmuTests.eq((int) crc.getValue(), a.call(l[0].symbols.get("crc32"), 0, in, text.length));
        a.w(size, text.length); EmuTests.eq(0, a.call(l[0].symbols.get("compress"), out, size, in, text.length)); Inflater i = new Inflater(); i.setInput(a.m, out, a.w(size)); byte[] back = new byte[text.length]; EmuTests.eq(text.length, i.inflate(back)); EmuTests.ok(Arrays.equals(text, back));
    }

    /** the main menu, drawn by the unit's own program: the symbols are there, and the knob moves the light on the ring */
    static void pictures() throws Throwable {
        System.setProperty("emu.3d", "true"); Starter s = EmuTests.running("test-3d"); s.keys().tap(Keys.Key.MENU); EmuTests.until(s, 1); int[] p = null; for (int i = 0; i < 300 && !(p != null && bright(p, 265, 290, 340, 330) > 20); i++) { Thread.sleep(100); if (Engine3D.picture() != null) p = Engine3D.picture().getRGB(0, 0, 800, 480, null, 0, 800); }
        EmuTests.eq(null, Engine3D.stopped()); EmuTests.ok(bright(p, 265, 290, 340, 330) > 20); EmuTests.ok(bright(p, 150, 145, 215, 192) > 20); Thread.sleep(1500); p = Engine3D.picture().getRGB(0, 0, 800, 480, null, 0, 800); double right = bright(p, 660, 285, 750, 330), middle = bright(p, 420, 345, 600, 370); s.keys().turn(1); Thread.sleep(2000); p = Engine3D.picture().getRGB(0, 0, 800, 480, null, 0, 800); EmuTests.ok(bright(p, 660, 285, 750, 330) < right * 0.8); EmuTests.ok(bright(p, 420, 345, 600, 370) > middle + 1);
        s.keys().tap(Keys.Key.CAR); EmuTests.until(s, 60138); for (int i = 0; i < 200 && bright(p, 300, 180, 500, 240) < 60; i++) { Thread.sleep(100); p = Engine3D.picture().getRGB(0, 0, 800, 480, null, 0, 800); } EmuTests.ok(bright(p, 300, 180, 500, 240) >= 60); EmuTests.eq(null, Engine3D.stopped()); EmuTests.eq(java.util.List.of(), s.errors()); s.close();
    }
    private static double bright(int[] p, int x0, int y0, int x1, int y1) { double b = 0; for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) { int c = p[y * 800 + x]; b += Math.max(c >> 16 & 255, Math.max(c >> 8 & 255, c & 255)); } return b / (x1 - x0) / (y1 - y0); }
}
