package emu;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Checks of the unpacker with small made-up updates; nothing in here comes from a real one. */
final class UnpackTests {
    static void all() throws Throwable { compression(); disk(); system(); update(); badUpdates(); }

    // ---- compression

    static String lzo(int room, int... code) throws IOException {
        byte[] in = new byte[code.length]; for (int i = 0; i < in.length; i++) in[i] = (byte) code[i];
        byte[] out = new byte[room]; return new String(out, 0, Lzo.unpack(in, 0, in.length, out, 0), StandardCharsets.ISO_8859_1);
    }
    static void compression() throws Throwable {
        EmuTests.eq("abcd", lzo(9, 21, 'a', 'b', 'c', 'd', 0x11, 0, 0));
        EmuTests.eq("abcdbcdX", lzo(9, 21, 'a', 'b', 'c', 'd', 0x40, 2 << 2 | 1, 'X', 0x11, 0, 0));                            // 3 bytes from 3 back, then one plain byte
        EmuTests.eq("abcdbcdXcdXYZ", lzo(20, 21, 'a', 'b', 'c', 'd', 0x40, 2 << 2 | 1, 'X', 0x5e, 'Y', 'Z', 0x11, 0, 0));       // the same distance once more; the plain bytes are counted in the same byte
        EmuTests.eq("abcdbcdXcdX", lzo(20, 21, 'a', 'b', 'c', 'd', 0x40, 2 << 2 | 1, 'X', 0x5c, 0x11, 0, 0));                 // 28 to 31 all mean that, 28 is the first
        EmuTests.eq("ab" + "b".repeat(74), lzo(99, 19, 'a', 'b', 0x20, 41, 0, 0, 0x11, 0, 0));                                 // a long run
        EmuTests.eq("abcdbcdXbc", lzo(20, 21, 'a', 'b', 'c', 'd', 0x40, 2 << 2 | 1, 'X', 0, 3 << 2, 0x11, 0, 0));                 // after single plain bytes a small code means 2 bytes
        String near = text(2000); int[] c = new int[2100]; int k = 0, rest = 2000 - 18; c[k++] = 0; while (rest > 255) { c[k++] = 0; rest -= 255; } c[k++] = rest; for (char x : near.toCharArray()) c[k++] = x;
        c[k++] = 1; c[k++] = 5 << 2; c[k++] = 0x11; EmuTests.eq(near + near.substring(2000 - 0x701 - 64 - 5, 2003 - 0x701 - 64 - 5), lzo(3000, Arrays.copyOf(c, k + 2)));      // after a run of plain bytes it means 3 bytes from further back
        String far = "0123456789".repeat(1700); int[] code = new int[far.length() + 200]; int n = 0, left = far.length() - 18; code[n++] = 0; while (left > 255) { code[n++] = 0; left -= 255; } code[n++] = left;
        for (char x : far.toCharArray()) code[n++] = x; code[n++] = 0x10 | 2; code[n++] = 600 >> 6; code[n++] = (600 & 63) << 2; code[n++] = 0x11; code[n++] = 0; code[n++] = 0;                            // 4 bytes from 0x4000 + 600 back
        EmuTests.eq(far + far.substring(far.length() - 0x4000 - 600, far.length() - 0x4000 - 596), lzo(20000, Arrays.copyOf(code, n)));
        EmuTests.fails(IOException.class, "damaged", () -> lzo(9, 21, 'a', 'b', 'c', 'd', 0x40, 9 << 2, 0x11, 0, 0));           // from before the beginning
        EmuTests.fails(IOException.class, "damaged", () -> lzo(3, 21, 'a', 'b', 'c', 'd', 0x11, 0, 0));                         // more than fits
        EmuTests.fails(IOException.class, "damaged", () -> lzo(9, 21, 'a', 'b'));                                               // cut off
        EmuTests.fails(IOException.class, "damaged", () -> lzo(9, 21, 'a', 'b', 'c', 'd'));                                     // no end mark
    }

    // ---- a QNX6 disk

    /** makes a disk image: every file is a block tree, the first inode is the root folder */
    static final class Disk {
        final int bs; final List<byte[]> blocks = new ArrayList<>(); final List<byte[]> inodes = new ArrayList<>(); final ByteArrayOutputStream names = new ByteArrayOutputStream(); int longNames;
        Disk(int bs) { this.bs = bs; inodes.add(null); }
        int block(byte[] data, int from) { byte[] b = new byte[bs]; System.arraycopy(data, from, b, 0, Math.min(bs, data.length - from)); blocks.add(b); return blocks.size() - 1; }
        /** size, 16 pointers and the depth of the tree */
        byte[] tree(byte[] data, int ptrAt, int levelAt, int room) {
            List<Integer> at = new ArrayList<>(); for (int p = 0; p < data.length; p += bs) at.add(block(data, p)); int levels = 0;
            while (at.size() > 16) { List<Integer> up = new ArrayList<>(); for (int i = 0; i < at.size(); i += bs / 4) { ByteBuffer b = le(bs); for (int k = 0; k < bs / 4; k++) b.putInt(i + k < at.size() ? at.get(i + k) : -1); up.add(block(b.array(), 0)); } at = up; levels++; }
            ByteBuffer n = le(room); n.putLong(0, data.length); for (int i = 0; i < 16; i++) n.putInt(ptrAt + 4 * i, i < at.size() ? at.get(i) : -1); n.put(levelAt, (byte) levels); return n.array();
        }
        int node(int mode, byte[] data) { byte[] n = tree(data, 36, 100, 128); ByteBuffer.wrap(n).order(ByteOrder.LITTLE_ENDIAN).putShort(32, (short) mode).put(101, (byte) 1); inodes.add(n); return inodes.size(); }
        int file(String text) { return node(0100644, text.getBytes(StandardCharsets.UTF_8)); }
        int link(String to) { return node(0120777, to.getBytes(StandardCharsets.UTF_8)); }
        byte[] entries(Object... nameAndNode) {
            ByteBuffer b = le(32 * (nameAndNode.length / 2 + 1)); b.position(32);                                               // the first one is a deleted entry
            for (int i = 0; i < nameAndNode.length; i += 2) {
                byte[] name = ((String) nameAndNode[i]).getBytes(StandardCharsets.UTF_8); int at = b.position(); b.putInt((Integer) nameAndNode[i + 1]);
                if (name.length <= 27) b.put((byte) name.length).put(name);
                else { b.put((byte) 255).put(new byte[3]).putInt(longNames++); ByteBuffer l = le(bs); l.putShort((short) name.length).put(name); names.writeBytes(l.array()); }
                b.position(at + 32);
            }
            return b.array();
        }
        int folder(Object... nameAndNode) { return node(040755, entries(nameAndNode)); }
        /** the root folder is made last, because it names all others, but it is number 1 */
        byte[] image(Object... nameAndNode) {
            int last = folder(nameAndNode); inodes.set(0, inodes.remove(last - 1)); ByteArrayOutputStream all = new ByteArrayOutputStream(); inodes.forEach(all::writeBytes);
            byte[] nodeTree = tree(all.toByteArray(), 8, 72, 80), nameTree = tree(names.toByteArray(), 8, 72, 80);
            ByteBuffer s = le(512); s.putInt(0, 0x68191122).putLong(8, 1).putInt(48, bs).putInt(52, inodes.size()).putInt(60, blocks.size()); s.position(72); s.put(nodeTree); s.position(232); s.put(nameTree); s.putInt(4, crc(s.array()));
            byte[] older = s.array().clone(); ByteBuffer o = ByteBuffer.wrap(older).order(ByteOrder.LITTLE_ENDIAN); o.putLong(8, 0).putInt(72 + 8, 999999); o.putInt(4, crc(older));                        // an older state of the disk, which must not be used
            byte[] img = new byte[0x3000 + bs * blocks.size() + 0x1000]; System.arraycopy(older, 0, img, 0x2000, 512); for (int i = 0; i < blocks.size(); i++) System.arraycopy(blocks.get(i), 0, img, 0x3000 + i * bs, bs); System.arraycopy(s.array(), 0, img, img.length - 0x1000, 512);
            return img;
        }
        static int crc(byte[] b) { int c = 0; for (int i = 8; i < 512; i++) { c ^= (b[i] & 255) << 24; for (int k = 0; k < 8; k++) c = c < 0 ? c << 1 ^ 0x04c11db7 : c << 1; } return c; }
    }
    static ByteBuffer le(int n) { return ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN); }
    static String text(int n) { StringBuilder b = new StringBuilder(); for (int i = 0; b.length() < n; i++) b.append(i).append(' '); return b.substring(0, n); }
    static final String LONG = "a-name-that-is-longer-than-the-27-letters-of-a-short-entry.txt";

    static byte[] app() {
        Disk d = new Disk(512); int big = d.file(text(1_300_000)), deep = d.folder(LONG, d.file("long"), "empty", d.file(""));
        return d.image(".", 1, "..", 1, "big.txt", big, "middle.txt", d.file(text(20_000)), "etc", d.folder(".", 1, "..", 1, "deep", deep, "start.sh", d.file("go")), "ln", d.link("etc/start.sh"));
    }
    static Map<String, String> read(Tree t) throws IOException {
        Map<String, String> m = new TreeMap<>(); t.each((path, kind, size, data) -> { byte[] b = kind == Tree.FOLDER ? new byte[0] : data.readAllBytes(); EmuTests.eq(kind == Tree.FOLDER ? 0L : size, (long) b.length); m.put(path, kind + new String(b, StandardCharsets.UTF_8)); }); return m;
    }
    static void disk() throws Throwable {
        Path f = EmuTests.temp().resolve("app.img"); Files.write(f, app()); Map<String, String> m;
        try (Tree t = Qnx6.open(f)) { m = read(t); }
        EmuTests.eq(Set.of("big.txt", "middle.txt", "etc", "etc/deep", "etc/deep/" + LONG, "etc/deep/empty", "etc/start.sh", "ln"), m.keySet());
        EmuTests.eq("f" + text(1_300_000), m.get("big.txt")); EmuTests.eq("f" + text(20_000), m.get("middle.txt")); EmuTests.eq("flong", m.get("etc/deep/" + LONG)); EmuTests.eq("f", m.get("etc/deep/empty")); EmuTests.eq("letc/start.sh", m.get("ln"));
        byte[] b = app(); b[b.length - 0x1000 + 20] ^= 1; Files.write(f, b); EmuTests.fails(IOException.class, "damaged", () -> { try (Tree t = Qnx6.open(f)) { read(t); } });      // the newer state is damaged, the older one leads nowhere
        Files.write(f, new byte[50_000]); EmuTests.fails(IOException.class, "not a QNX6 disk", () -> Qnx6.open(f)); Files.write(f, new byte[10]); EmuTests.fails(IOException.class, "not a QNX6 disk", () -> Qnx6.open(f));
        Disk loop = new Disk(1024); Files.write(f, loop.image("again", 1)); EmuTests.fails(IOException.class, "damaged", () -> { try (Tree t = Qnx6.open(f)) { read(t); } });            // a folder inside itself
    }

    // ---- the compressed system image

    static byte[] plain(Object... entries) {                                                                                    // kind and path, content
        ByteBuffer dir = le(20_000); ByteArrayOutputStream data = new ByteArrayOutputStream(); int dataAt = 92 + 20_000;
        for (int i = 0; i < entries.length; i += 2) {
            String e = (String) entries[i]; byte[] path = (e.substring(1) + "\0").getBytes(StandardCharsets.UTF_8), c = ((String) entries[i + 1]).getBytes(StandardCharsets.UTF_8); char kind = e.charAt(0);
            int head = 24 + (kind == 'f' ? 8 : kind == 'l' ? 4 : 0), size = (head + path.length + (kind == 'l' ? c.length + 1 : 0) + 3) / 4 * 4, at = dir.position();
            dir.putShort((short) size).putShort((short) 0).putInt(i).putInt(kind == 'f' ? 0100755 : kind == 'l' ? 0120777 : 040755).putInt(0).putInt(0).putInt(0);
            if (kind == 'f') { dir.putInt(dataAt + data.size()).putInt(c.length); data.writeBytes(c); } if (kind == 'l') dir.putShort((short) path.length).putShort((short) c.length);
            dir.put(path); if (kind == 'l') dir.put(c); dir.position(at + size);
        }
        ByteBuffer b = le(dataAt + data.size() + 4); b.put("imagefs".getBytes()).put((byte) 4).putInt(b.capacity()).putInt(92 + dir.position()).putInt(92); b.position(92); b.put(dir.array()); b.put(data.toByteArray()); return b.array();
    }
    /** stored in pieces as in the update, but with plain bytes only */
    static byte[] packed(byte[] image, int piece) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(); ByteBuffer head = le(2048); head.put("LZOZ".getBytes()).putInt(piece);
        for (int p = 0; p < image.length; p += piece) {
            int n = Math.min(piece, image.length - p), left = n - 18, size = 1; out.write(0); while (left > 255) { out.write(0); left -= 255; size++; } out.write(left); out.write(image, p, n); out.write(0x11); out.write(0); out.write(0); size += 1 + n + 3;
            head.putInt(size); while (out.size() % 512 != 0) out.write(255);
        }
        byte[] r = new byte[2048 + out.size() + 3000]; Arrays.fill(r, (byte) 255); System.arraycopy(head.array(), 0, r, 0, 2048); System.arraycopy(out.toByteArray(), 0, r, 2048, out.size()); return r;
    }
    static byte[] stage2() { return packed(plain("d", "", "detc", "", "fifs/main.jxe", text(70_000), "lifs/other", "main.jxe", "fbin/run", "r", "fempty", ""), 32768); }
    static void system() throws Throwable {
        Path f = EmuTests.temp().resolve("s.img"); Files.write(f, stage2()); Map<String, String> m; try (Tree t = BootImage.open(f)) { m = read(t); }
        EmuTests.eq(Map.of("etc", "d", "ifs/main.jxe", "f" + text(70_000), "ifs/other", "lmain.jxe", "bin/run", "fr", "empty", "f"), m);
        byte[] cut = Arrays.copyOf(stage2(), 60_000); Files.write(f, cut); EmuTests.fails(IOException.class, "damaged", () -> BootImage.open(f));
        Files.write(f, new byte[5000]); EmuTests.fails(IOException.class, "not a system image", () -> BootImage.open(f)); Files.write(f, packed(new byte[40_000], 32768)); EmuTests.fails(IOException.class, "not a system image", () -> BootImage.open(f));
    }

    // ---- the whole update

    static String sha(byte[] b, int from, int n) throws Exception { MessageDigest d = MessageDigest.getInstance("SHA-1"); d.update(b, from, n); return HexFormat.of().formatHex(d.digest()); }
    static String section(String module, String hw, String file, byte[] b) throws Exception {
        StringBuilder s = new StringBuilder("\n[MMX2\\" + module + "\\" + hw + "\\default\\application]\nFileName = \"" + file + "\"\nFileSize = \"" + b.length + "\"\nCheckSumSize = \"30000\"\n");
        for (int p = 0, i = 0; p < b.length; p += 30000, i++) s.append("CheckSum").append(i == 0 ? "" : i).append(" = \"").append(sha(b, p, Math.min(30000, b.length - p))).append("\"\n"); return s.toString();
    }
    static Path makeUpdate() throws Throwable {
        Path u = EmuTests.temp().resolve("update"); byte[] old = new Disk(1024).image("old", 1), app = app(), sys = stage2();
        for (String hw : List.of("50", "70")) { Files.createDirectories(u.resolve("MMX2/app/" + hw + "/default")); Files.createDirectories(u.resolve("MMX2/mifs-stage2/" + hw + "/default")); Files.write(u.resolve("MMX2/app/" + hw + "/default/app.img"), hw.equals("50") ? old : app); Files.write(u.resolve("MMX2/mifs-stage2/" + hw + "/default/mifs-stage2.img"), sys); }
        EmuTests.write(u.resolve("metainfo2.txt"), "# made up\n[common]\nrelease = \"MHI2_XX_TEST_K0001\"\n" + section("app", "50", "app.img", old) + section("mifs-stage2", "50", "mifs-stage2.img", sys) + section("app", "70", "app.img", app) + section("mifs-stage2", "70", "mifs-stage2.img", sys) + "\n[MMX2\\app\\71\\default\\application]\nLink = \"[MMX2\\app\\70\\default\\application]\"\n");
        return u;
    }
    static void update() throws Throwable {
        Path u = makeUpdate(), to = EmuTests.temp(); List<String> said = new ArrayList<>(); Path unit = Unpack.run(u, to, null, said::add);
        EmuTests.eq(to.resolve("MHI2_XX_TEST_K0001/unit"), unit); EmuTests.eq(text(1_300_000), EmuTests.read(unit.resolve("mnt/app/big.txt"))); EmuTests.eq(text(70_000), EmuTests.read(unit.resolve("ifs/main.jxe"))); EmuTests.eq("long", EmuTests.read(unit.resolve("mnt/app/etc/deep/" + LONG))); EmuTests.eq(8L, EmuTests.countFiles(unit));
        EmuTests.ok(Files.isDirectory(unit.resolve("etc"))); EmuTests.eq(List.of("/ifs/other -> main.jxe", "/mnt/app/ln -> etc/start.sh"), Files.readAllLines(unit.resolveSibling("links.txt")));
        // a second time there is nothing to do; what somebody changed in the folder stays
        EmuTests.write(unit.resolve("bin/run"), "mine"); EmuTests.eq(unit, Unpack.run(u, to, null, said::add)); EmuTests.eq("mine", EmuTests.read(unit.resolve("bin/run")));
        // the folder above the update, or the MMX2 folder in it, is understood as well
        EmuTests.ok(Files.exists(Unpack.run(u.getParent(), EmuTests.temp(), null, said::add))); EmuTests.ok(Files.exists(Unpack.run(u.resolve("MMX2"), EmuTests.temp(), null, said::add)));
        // rest of a run that was cut off
        Path cut = EmuTests.temp(); EmuTests.write(cut.resolve("MHI2_XX_TEST_K0001.part/unit/rest.txt"), "x"); Path again = Unpack.run(u, cut, null, said::add); EmuTests.eq(8L, EmuTests.countFiles(again)); EmuTests.ok(!Files.exists(cut.resolve("MHI2_XX_TEST_K0001.part")));
    }
    static void badUpdates() throws Throwable {
        Path to = EmuTests.temp(), empty = EmuTests.temp(); EmuTests.fails(EmuException.class, "metainfo2.txt", () -> Unpack.run(empty, to, null, s -> { })); EmuTests.fails(EmuException.class, "not found", () -> Unpack.run(empty.resolve("nothing"), to, null, s -> { }));
        Path u = makeUpdate(), img = u.resolve("MMX2/app/70/default/app.img"); EmuTests.fails(EmuException.class, "50, 70", () -> Unpack.run(u, to, "60", s -> { }));
        byte[] good = Files.readAllBytes(img), bad = good.clone(); bad[700_000] ^= 1; Files.write(img, bad); EmuTests.fails(EmuException.class, "app.img is damaged", () -> Unpack.run(u, to, null, s -> { }));
        Files.write(img, Arrays.copyOf(good, good.length - 5000)); EmuTests.fails(EmuException.class, "app.img is not complete", () -> Unpack.run(u, to, null, s -> { })); Files.delete(img); EmuTests.fails(EmuException.class, "app.img is missing", () -> Unpack.run(u, to, null, s -> { }));
        EmuTests.ok(!Files.exists(to.resolve("MHI2_XX_TEST_K0001")));
        // names that would leave the folder, or that Windows cannot tell apart
        for (String[] x : new String[][]{{"f../out.txt", "name"}, {"f/../../out.txt", "name"}, {"fa:b", "name"}, {"fa\\b", "name"}}) { Path v = makeUpdate(); system(v, packed(plain(x[0], "x"), 32768)); EmuTests.fails(EmuException.class, x[1], () -> Unpack.run(v, to, null, s -> { })); }
        Path w = makeUpdate(); system(w, packed(plain("fbin/Run", "1", "fbin/run", "2"), 32768)); EmuTests.fails(EmuException.class, "bin/run", () -> Unpack.run(w, to, null, s -> { })); EmuTests.ok(!Files.exists(to.resolve("MHI2_XX_TEST_K0001"))); EmuTests.ok(!Files.exists(to.resolve("out.txt")) && !Files.exists(to.getParent().resolve("out.txt")));
        // a release name must not lead somewhere else either
        Path n = makeUpdate(); EmuTests.write(n.resolve("metainfo2.txt"), EmuTests.read(n.resolve("metainfo2.txt")).replace("MHI2_XX_TEST_K0001", "../K0001")); EmuTests.fails(EmuException.class, "release", () -> Unpack.run(n, to, null, s -> { }));
    }
    /** another system image in the update, with matching checksums */
    static void system(Path u, byte[] b) throws Throwable { put(u, "mifs-stage2", "mifs-stage2.img", b); }
    static void put(Path u, String module, String file, byte[] b) throws Throwable {
        Files.write(u.resolve("MMX2/" + module + "/70/default/" + file), b); String m = EmuTests.read(u.resolve("metainfo2.txt")), head = "\n[MMX2\\" + module + "\\70"; int at = m.indexOf(head), end = m.indexOf("\n[", at + 2);
        Files.writeString(u.resolve("metainfo2.txt"), m.substring(0, at) + section(module, "70", file, b) + m.substring(end));
    }
}
