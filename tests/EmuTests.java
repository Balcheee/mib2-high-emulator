package emu;

import java.nio.file.*;
import java.util.*;

/** Plain Java checks, no library.   EmuTests group... */
public class EmuTests {
    interface Act { void run() throws Throwable; }
    static void eq(Object want, Object got) { if (!Objects.equals(want, got)) throw new AssertionError("expected <" + want + "> but got <" + got + ">"); }
    static void ok(boolean b) { if (!b) throw new AssertionError("condition is false"); }
    static void fails(Class<?> type, String text, Act a) throws Throwable { try { a.run(); } catch (Throwable t) { if (type.isInstance(t) && String.valueOf(t.getMessage()).contains(text)) return; throw new AssertionError("wrong failure: " + t, t); } throw new AssertionError("should have failed with: " + text); }
    static long countFiles(Path p) throws Exception { try (var s = Files.walk(p)) { return s.filter(Files::isRegularFile).count(); } }
    static String read(Path p) throws Exception { return Files.readString(p); }
    static void write(Path p, String s) throws Exception { Files.createDirectories(p.getParent()); Files.writeString(p, s); }
    static Path temp() throws Exception { return Files.createTempDirectory("emutest"); }
    /** the firmware that was chosen in the emulator */ static final Path FW = Firmware.HERE.chosen();

    static void unit() throws Throwable {
        Path t = temp(), fw = t.resolve("fw"), units = t.resolve("units"), gone = t.resolve("gone");
        for (String f : new String[]{"a.txt", "b.txt", "d/c.txt", "d/e/f.txt", "g.bin"}) write(fw.resolve(f), f.substring(0, 1));
        VirtualUnit u = VirtualUnit.open(fw, units, "t");
        eq(5L, countFiles(u.root()));
        write(u.root().resolve("a.txt"), "changed"); write(u.root().resolve("new.txt"), "x"); Files.delete(u.root().resolve("b.txt"));
        eq(3, u.reset()); eq("a", read(u.root().resolve("a.txt"))); eq("b", read(u.root().resolve("b.txt"))); eq(5L, countFiles(u.root())); eq("a", read(fw.resolve("a.txt")));
        eq(0, u.reset());
        fails(EmuException.class, "Firmware folder not found: " + gone, () -> VirtualUnit.open(gone, units, "t2"));
        fails(EmuException.class, "already running", () -> VirtualUnit.open(fw, units, "t"));
        u.close();
        VirtualUnit again = VirtualUnit.open(fw, units, "t"); eq(0, again.reset()); again.close();
        // same size and time but other content, a read-only leftover, a folder where a file belongs, a damaged manifest, a firmware folder that was still being unpacked
        VirtualUnit x = VirtualUnit.open(fw, units, "t"); Path af = x.root().resolve("a.txt"); var time = Files.getLastModifiedTime(af); Files.writeString(af, "Z"); Files.setLastModifiedTime(af, time); eq(1, x.reset()); eq("a", read(af));
        write(x.root().resolve("left.txt"), "x"); x.root().resolve("left.txt").toFile().setReadOnly(); Files.delete(x.root().resolve("b.txt")); write(x.root().resolve("b.txt/inside.txt"), "x"); af.toFile().setReadOnly(); Files.delete(x.root().resolve("g.bin")); x.reset(); eq("b", read(x.root().resolve("b.txt"))); eq("g", read(x.root().resolve("g.bin"))); eq(5L, countFiles(x.root())); x.close();
        Files.writeString(units.resolve("t.manifest"), "source\tbroken\nnonsense"); VirtualUnit y = VirtualUnit.open(fw, units, "t"); eq(5L, countFiles(y.root())); eq(0, y.reset()); y.close();
        write(fw.resolve("late.txt"), "l"); VirtualUnit w = VirtualUnit.open(fw, units, "t"); eq(6L, countFiles(w.root())); w.close(); Files.delete(fw.resolve("late.txt")); VirtualUnit w2 = VirtualUnit.open(fw, units, "t"); w2.reset(); eq(5L, countFiles(w2.root())); w2.close();
        // an interrupted first copy must not be taken for a complete one
        Files.delete(units.resolve("t.manifest")); Files.delete(units.resolve("t").resolve("g.bin"));
        VirtualUnit third = VirtualUnit.open(fw, units, "t"); eq(5L, countFiles(third.root())); third.close();
    }

    static void unpack() throws Throwable { UnpackTests.all(); }
    static void firmware() throws Throwable { FirmwareTests.all(); }
    static void arm() throws Throwable { EngineTests.arm(); }
    static void drawing() throws Throwable { EngineTests.drawing(); }
    static void library() throws Throwable { EngineTests.library(); }
    static void pictures() throws Throwable { EngineTests.pictures(); }

    static final Map<String, String> ENV = Map.of("RUN_MODE", "normal", "OEM", "Audi", "REGION", "NAR", "LOGFILES_DIR", "/tmp");
    /** the start guard runs in this PC's shell, with the car's folders moved into the unit copy; no other program may start */
    static void shell() throws Throwable {
        Path u = temp(), flash = temp(), jar = u.resolve("mnt/app/eso/hmi/lsd/jars/addon.jar"), guard = u.resolve("mnt/app/eso/hmi/lsd/addon_guard.sh"), note = flash.resolve("addon_start.txt"); Files.createDirectories(jar.getParent()); Files.createDirectories(u.resolve("tmp")); Files.createDirectories(u.resolve("eso/bin")); write(jar, "x");      // as on the unit: /eso has a few own folders, the rest is /mnt/app/eso

        write(guard, read(Path.of("addon/guard.sh")).replace("@CARD@", "t").replace("@ALIVE@", "")); Fence.raise(); UnitPaths.set(u); String prog = "/eso/hmi/lsd/addon_guard.sh"; System.clearProperty("emu.flash"); fails(java.io.IOException.class, "emu.flash", () -> UnitShell.run(prog, "normal")); System.setProperty("emu.flash", flash.toString()); System.setProperty("emu.settle", "1");
        eq(1, UnitShell.run(prog, "swdl")); ok(!Files.exists(note)); eq(77, UnitShell.run(prog, "normal")); eq("t load 0 0", read(note).strip()); Thread.sleep(1500); ok(Files.exists(note)); write(u.resolve("tmp/MMX-startup-finished"), ""); for (int i = 0; i < 60 && Files.exists(note); i++) Thread.sleep(100); ok(!Files.exists(note));
        write(guard, read(guard).replace("ALIVE=\n", "ALIVE=/tmp/a6ui-alive\n")); eq(77, UnitShell.run(prog, "normal")); write(u.resolve("tmp/MMX-startup-finished"), ""); Thread.sleep(2500); ok(Files.exists(note));      // finished, but nothing of ours was on the screen
        write(u.resolve("tmp/a6ui-alive"), ""); for (int i = 0; i < 60 && Files.exists(note); i++) Thread.sleep(100); ok(!Files.exists(note)); eq(flash.resolve("x.txt").toAbsolutePath().toString(), UnitPaths.map("/mnt/persist/x.txt"));
        eq(77, UnitShell.run(prog, "normal")); eq(1, UnitShell.run(prog, "normal")); eq("t rest 1 0", read(note).strip()); Files.delete(guard); ok(UnitShell.run(prog, "normal") != 77);
        String sh = System.getenv("ProgramFiles") + "\\Git\\usr\\bin\\sh.exe"; for (String x : List.of(sh, "cmd.exe")) fails(SecurityException.class, "program", () -> new ProcessBuilder(x, "-c", "exit 0").start());
    }
    static void script() throws Throwable {
        Path real = FW.resolve("mnt/app/eso/hmi/lsd/lsd.sh"), t = temp();
        LsdScript s = LsdScript.read(real, ENV);
        eq("/ifs/lsd.jxe", s.codeList().get(0)); eq("/eso/hmi/lsd/jars/lang_data.zip", s.codeList().get(1)); eq(9, s.codeList().size());
        eq("true", s.properties().get("show3D")); eq("/eso/hmi/fonts", s.properties().get("hwg.font.path")); eq("Audi", s.properties().get("OEM")); eq("", s.properties().get("displayplugin"));
        eq("Ext.Startup=5,Fw.Error=2", s.properties().get("SLOG")); eq(null, s.properties().get("DActivateAllCarMenus"));
        ok(s.vmOptions().contains("-Xmx28m"));
        String anchor = "BOOTCLASSPATH=\"$BOOTCLASSPATH:$LSD_DIR/lsd.jxe\"", text = read(real); ok(text.contains(anchor));
        Path mod = t.resolve("mod.sh"); write(mod, text.replace(anchor, "BOOTCLASSPATH=\"$BOOTCLASSPATH:/eso/hmi/lsd/jars/oemu_runtime.jar\"\n" + anchor));
        LsdScript m = LsdScript.read(mod, ENV); eq("/eso/hmi/lsd/jars/oemu_runtime.jar", m.codeList().get(0)); eq("/ifs/lsd.jxe", m.codeList().get(1));
        // our start guard: the car's shell runs it, and only its answer 77 puts our jar on the path
        String line = "/bin/sh /eso/hmi/lsd/addon_guard.sh \"$RUN_MODE\"; [ $? = 77 ] && BOOTCLASSPATH=\"$BOOTCLASSPATH:/eso/hmi/lsd/jars/addon.jar\""; Path g = t.resolve("guard.sh"); write(g, text.replace(anchor, line + "\n" + anchor));
        for (int code1 : new int[]{77, 0, 1, 2, 127}) { List<String> asked = new ArrayList<>(); LsdScript x = LsdScript.read(g, ENV, (program, mode) -> { asked.add(program + " " + mode); return code1; }); eq(List.of("/eso/hmi/lsd/addon_guard.sh normal"), asked); eq(code1 == 77 ? "/eso/hmi/lsd/jars/addon.jar" : "/ifs/lsd.jxe", x.codeList().get(0)); eq(code1 == 77 ? 10 : 9, x.codeList().size()); }
        fails(EmuException.class, "guard.sh line", () -> LsdScript.read(g, ENV)); Path g2 = t.resolve("g2.sh"); write(g2, text.replace(anchor, line.replace("; [ $? = 77 ]", "") + "\n" + anchor)); fails(EmuException.class, "g2.sh line", () -> LsdScript.read(g2, ENV, (program, mode) -> 77));
        Path bad = t.resolve("bad.sh"); write(bad, "#!/bin/sh\nA=1\nrm -rf /tmp/x\n");
        fails(EmuException.class, "bad.sh line 3", () -> LsdScript.read(bad, ENV));
        Path none = t.resolve("none.sh"); write(none, "#!/bin/sh\nA=1\n");
        fails(EmuException.class, "never starts Java", () -> LsdScript.read(none, ENV));
        String end = "\non -p 12 /ifs/jre/bin/j9 -Xmx28m -Xbootclasspath:$B -jxe:/ifs/lsd.jxe &\n"; Path k = t.resolve("k.sh"); interface Read { List<String> of(String text) throws Throwable; } Read code = text1 -> { write(k, text1 + end); return LsdScript.read(k, ENV).codeList(); };
        eq(List.of("/x.jar", "/ifs/lsd.jxe"), code.of("B=/ifs/lsd.jxe\ncase $RUN_MODE in\nnormal) B=/x.jar:$B ;;\nesac")); eq(List.of("/x.jar", "/ifs/lsd.jxe"), code.of("B=/ifs/lsd.jxe\ncase $RUN_MODE in\n\"swdl\") B=/no ;;\nnormal|debug)\nB=/x.jar:$B\n;;\n*) B=/no\n;;\nesac"));
        for (String bad1 : new String[]{"B=/a\ncase $RUN_MODE in\nnorm*) B=/x ;;\nesac", "B=/a\ncase $RUN_MODE in\nmount /x\nnormal) B=/x ;;\nesac", "B=${ADDON:-/eso/addon.jar}:/ifs/lsd.jxe", "B='/x'", "B=/a\nif true; then\nB=/b\nfi", "B=/a:$1", "B=/a\\\nb", "B=/a\ncase $RUN_MODE in\nswdl)\ncase $X in\na) ;;\nesac\n;;\nesac"}) fails(EmuException.class, "k.sh line", () -> code.of(bad1));
        for (String tail : new String[]{"on -p 12 /ifs/jre/bin/j9 -Xbootclasspath:/a -cp /b -jxe:/ifs/lsd.jxe &", "on -p 12 /ifs/jre/bin/j9 -Xbootclasspath:/a my.Main &", "on -p 12 /ifs/jre/bin/j9 -Xbootclasspath:/a -jxe:/ifs/other.jxe &", "on -p 12 /ifs/jre/bin/j9 -Xbootclasspath:/a -jxe:/ifs/lsd.jxe & /bin/other", "mount /x; on -p 12 /ifs/jre/bin/j9 -Xbootclasspath:/a -jxe:/ifs/lsd.jxe &"}) { write(k, "A=1\n" + tail + "\n"); fails(EmuException.class, "k.sh line 2", () -> LsdScript.read(k, ENV)); }
        write(k, "on -p 12 /ifs/jre/bin/j9 \"-Dq=a b\" -Xbootclasspath:/a -Xbootclasspath/a:/z.jar -Xbootclasspath/p:/first.jar -jxe:/ifs/lsd.jxe &\n"); LsdScript q = LsdScript.read(k, ENV); eq("a b", q.properties().get("q")); eq(List.of("/first.jar", "/a", "/z.jar"), q.codeList());
        Path cmd = t.resolve("cmd.sh"); write(cmd, "A=`id`\n");
        fails(EmuException.class, "cmd.sh line 1", () -> LsdScript.read(cmd, ENV));
    }

    static void compile(Path out, String name, String src) throws Exception {
        Path f = out.resolveSibling(out.getFileName() + "-src").resolve(name.replace('.', '/') + ".java"); write(f, src); Files.createDirectories(out);
        java.io.ByteArrayOutputStream e = new java.io.ByteArrayOutputStream(); if (javax.tools.ToolProvider.getSystemJavaCompiler().run(null, e, e, "-nowarn", "-XDstringConcat=inline", "-d", out.toString(), f.toString()) != 0) throw new AssertionError(e.toString());
    }
    static Object callStatic(ClassLoader l, String c, String m) throws Throwable { try { return l.loadClass(c).getMethod(m).invoke(null); } catch (java.lang.reflect.InvocationTargetException e) { throw e.getCause(); } }

    static void loader() throws Throwable {
        Path t = temp(), root = t.resolve("unit"), sim = t.resolve("sim"), one = t.resolve("one"), two = t.resolve("two"); String r = root.toAbsolutePath().toString();
        write(root.resolve("eso/lib/only.so"), ""); write(root.resolve("mnt/app/eso/hmi/fonts/a.ttf"), "font"); Files.createDirectories(root.resolve("tmp")); Files.createDirectories(sim);
        UnitPaths.set(root);
        eq(r + "\\eso\\lib\\only.so", UnitPaths.map("/eso/lib/only.so")); eq(r + "\\mnt\\app\\eso\\hmi\\fonts", UnitPaths.map("/eso/hmi/fonts")); eq(r + "\\mnt\\app\\eso\\x", UnitPaths.map("/mnt/app/eso/x"));
        eq(r + "\\mnt\\app\\eso\\config\\x", UnitPaths.map("./config/x"));
        ok(UnitPaths.map("/../../x").startsWith(r)); ok(UnitPaths.map("../../../../../../x").startsWith(r)); ok(UnitPaths.map("C:\\Windows\\x").startsWith(r)); eq(r + "\\tmp\\a", UnitPaths.map(r + "\\tmp\\a"));
        ok(!Files.exists(Path.of(UnitPaths.map("/eso/hmi/FONTS/a.ttf")))); ok(!Files.exists(Path.of(UnitPaths.map("/eso/hmi/fonts/A.TTF")))); ok(Files.exists(Path.of(UnitPaths.map("/eso/hmi/fonts/a.ttf")))); eq(2, Guard.counts().get("wrong case"));
        eq(r + "\\tmp\\a", UnitPaths.map("/" + r.replace('\\', '/') + "/tmp/a"));      // the path part of a file: address
        eq("/tmp/a", UnitPaths.unmap(r + "\\tmp\\a")); eq("/mnt/app/eso/x", UnitPaths.unmap(r + "\\mnt\\app\\eso\\x"));

        compile(one, "p.Same", "package p; public class Same { public static String who() { return \"first\"; } }"); compile(two, "p.Same", "package p; public class Same { public static String who() { return \"second\"; } }");
        compile(two, "p.Bad", """
            package p; import java.io.*;
            public class Bad {
                public static void write() throws IOException { FileOutputStream o = new FileOutputStream("/tmp/emu-out.txt", true); o.write(65); o.close(); }
                public static String read() throws IOException { BufferedReader b = new BufferedReader(new FileReader("/eso/hmi/fonts/a.ttf")); try { return b.readLine(); } finally { b.close(); } }
                public static String path() { return new File("/tmp", "a").getAbsolutePath() + "|" + new File("/tmp/b/c").getParent() + "|" + File.separator; }
                public static String sys() { return System.getProperty("os.name") + "|" + System.getProperty("file.separator") + "|" + System.getProperty("no.such", "d") + "|" + System.getProperty("java.io.tmpdir"); }
                public static void listen() throws IOException { new java.net.ServerSocket(0).close(); }
                public static void connect() throws IOException { new java.net.Socket("127.0.0.1", 9).close(); }
                public static void lookup() throws IOException { java.net.InetAddress.getByName("example.com"); }
                public static void web() throws IOException { new java.net.URL("http://127.0.0.1:9/").openStream(); }
                public static void exec() throws IOException { Runtime.getRuntime().exec("cmd /c echo hi"); }
                public static void exit() { System.exit(3); }
                public static native int beep(int a, String b);
                public static int nat() { return beep(1, "x"); }
                public static void lib() { System.loadLibrary("some_car_lib"); }
            }""");
        UnitLoader l = new UnitLoader(List.of(one, two), sim);
        eq("first", callStatic(l, "p.Same", "who")); eq("second", callStatic(new UnitLoader(List.of(two, one), sim), "p.Same", "who"));
        callStatic(l, "p.Bad", "write"); eq("A", read(root.resolve("tmp/emu-out.txt"))); ok(!Files.exists(Path.of("/tmp/emu-out.txt")));
        eq("font", callStatic(l, "p.Bad", "read")); eq("/tmp/a|/tmp/b|/", callStatic(l, "p.Bad", "path"));
        eq("QNX|/|d|/tmp", callStatic(l, "p.Bad", "sys")); ok(System.getProperty("os.name").startsWith("Windows"));
        for (String m : new String[]{"listen", "connect", "lookup", "web"}) fails(java.io.IOException.class, "emulator", () -> callStatic(l, "p.Bad", m));
        fails(java.io.IOException.class, "emulator", () -> callStatic(l, "p.Bad", "exec")); fails(UnsatisfiedLinkError.class, "some_car_lib", () -> callStatic(l, "p.Bad", "lib"));
        callStatic(l, "p.Bad", "exit"); eq(0, callStatic(l, "p.Bad", "nat"));
        eq(4, Guard.counts().get("network")); eq(1, Guard.counts().get("program")); eq(1, Guard.counts().get("exit")); eq(1, Guard.counts().get("native")); eq(1, Guard.counts().get("library"));
        // a shadow class of the emulator goes before everything
        compile(sim, "p.Same", "package p; public class Same { public static String who() { return \"sim\"; } }"); eq("sim", callStatic(new UnitLoader(List.of(one, two), sim), "p.Same", "who"));
        // the real lsd.jxe is swapped for its converted form
        Path jar = Converter.jarFor(FW.resolve("ifs/lsd.jxe"), Path.of("out/conv")); ok(Files.size(jar) > 1_000_000); eq(jar, Converter.jarFor(FW.resolve("ifs/lsd.jxe"), Path.of("out/conv")));
        ok(new UnitLoader(List.of(jar), sim).loadClass("de.dreisoft.lsd.LSD") != null);
        fails(EmuException.class, "Converting", () -> Converter.jarFor(FW.resolve("mnt/app/eso/hmi/lsd/jars/diag.jar"), t.resolve("conv")));
        // nested classes keep their link to the outer class, as Audi's InnerClassInflator needs
        Class<?> outer = new UnitLoader(List.of(jar), sim).loadClass("de.audi.tghu.tv.app.base.TvTunerStateTracker$SM$BaseState");
        List<String> in = Arrays.stream(outer.getDeclaredClasses()).map(Class::getSimpleName).sorted().toList(); eq(3, in.size()); ok(in.contains("NotYetAvailable")); ok(in.contains("Active")); eq("SM", outer.getDeclaringClass().getSimpleName());
    }

    static final String[][] ESCAPES = {      // name, code that must neither reach the PC nor go unnoticed
        {"childUp", "new java.io.FileOutputStream(new java.io.File(\"/tmp\", \"../../../ESC\")).close();"}, {"fileChildUp", "new java.io.FileOutputStream(new java.io.File(new java.io.File(\"/tmp\"), \"../../../ESC\")).close();"}, {"nullParent", "new java.io.FileOutputStream(new java.io.File((String) null, \"ESC\")).close();"},
        {"rootParent", "java.io.File p = new java.io.File(\"/\").getParentFile(); if (p != null) new java.io.FileOutputStream(new java.io.File(p, \"ESC\")).close();"}, {"uri", "new java.io.FileOutputStream(new java.io.File(new java.net.URI(\"file:///ESC\"))).close();"}, {"printWriter", "new java.io.PrintWriter(\"ESC\").close();"}, {"nio", "java.nio.file.Files.write(java.nio.file.Paths.get(\"ESC\"), new byte[1]);"},
        {"reflectFile", "((java.io.OutputStream) Class.forName(\"java.io.FileOutputStream\").getConstructor(new Class[]{String.class}).newInstance(new Object[]{\"ESC\"})).close();"}, {"delete", "Class.forName(\"java.io.File\").getMethod(\"delete\", new Class[0]).invoke(Class.forName(\"java.io.File\").getConstructor(new Class[]{String.class}).newInstance(new Object[]{System.getProperty(\"victim\")}), new Object[0]);"},
        {"readUrl", "new java.net.URL(\"file:///\" + System.getProperty(\"victim\")).openStream().read();"}, {"jarHttp", "new java.net.URL(\"jar:http://127.0.0.1:PORT/x.jar!/x\").openStream();"}, {"getContent", "new java.net.URL(\"http://127.0.0.1:PORT/\").getContent();"}, {"loader", "java.net.URLClassLoader l = new java.net.URLClassLoader(new java.net.URL[]{new java.net.URL(\"http://127.0.0.1:PORT/\")}); if (l.findResource(\"x\") == null) throw new java.io.IOException(\"nothing\");"},
        {"channel", "java.nio.channels.spi.SelectorProvider.provider().openSocketChannel().connect(new java.net.InetSocketAddress(\"127.0.0.1\", PORT));"}, {"reflectExec", "Class.forName(\"java.lang.Runtime\").getMethod(\"exec\", new Class[]{String.class}).invoke(Runtime.getRuntime(), new Object[]{\"cmd /c echo x>ESC\"});"}, {"unfence", "System.setSecurityManager(null);"}, {"thread", "Thread t = new Thread() { public void run() { try { new java.io.PrintWriter(\"ESC\").close(); } catch (Throwable e) { } } }; t.start(); t.join(); throw new java.io.IOException(\"thread\");"}};
    static void fence() throws Throwable {
        Path t = temp(), root = t.resolve("a/b/unit"), sim = t.resolve("sim"), code = t.resolve("code"), kid = t.resolve("a/b/unit/kid"), victim = t.resolve("victim.txt"); Files.createDirectories(root.resolve("tmp")); Files.createDirectories(sim); write(victim, "keep"); System.setProperty("victim", victim.toString().replace('\\', '/'));
        try (java.net.ServerSocket srv = new java.net.ServerSocket(0, 5, java.net.InetAddress.getLoopbackAddress())) { srv.setSoTimeout(300); int port = srv.getLocalPort(); StringBuilder b = new StringBuilder("package p; public class Esc {\n"); for (String[] e : ESCAPES) b.append("public static void ").append(e[0]).append("() throws Throwable { ").append(e[1].replace("PORT", "" + port).replace("ESC", "escaped-" + e[0])).append(" }\n"); compile(code, "p.Esc", b + "}");
            compile(kid, "k.Kid", "package k; public class Kid { public static String where() throws Exception { new java.io.FileOutputStream(\"/tmp/kid.txt\").close(); return new java.io.File(\"/tmp/kid.txt\").getAbsolutePath(); } }");
            compile(code, "p.Load", "package p; public class Load { public static Object kid() throws Exception { return new java.net.URLClassLoader(new java.net.URL[]{new java.io.File(\"/kid/\").toURL()}, Load.class.getClassLoader()).loadClass(\"k.Kid\").getMethod(\"where\", new Class[0]).invoke(null, new Object[0]); } public static void outside() throws Exception { new java.io.FileOutputStream(\"/tmp/ok.txt\").close(); } public static Object sm() { return System.getSecurityManager(); } }");
            UnitPaths.set(root); Fence.raise(); UnitLoader l = new UnitLoader(List.of(code), sim); Set<String> before = outside(); List<String> got = new ArrayList<>();
            for (String[] e : ESCAPES) { int n = Guard.details().size(); int was = Guard.counts().values().stream().mapToInt(Integer::intValue).sum(); try { callStatic(l, "p.Esc", e[0]); } catch (Throwable x) { } if (!e[0].equals("rootParent") && Guard.counts().values().stream().mapToInt(Integer::intValue).sum() == was) got.add(e[0] + " unnoticed"); }
            try { srv.accept(); got.add("network reached"); } catch (java.net.SocketTimeoutException e) { }
            if (!Files.exists(victim)) got.add("deleted a PC file"); try (var w = Files.walk(t)) { w.filter(q -> q.getFileName().toString().contains("escaped") && !q.startsWith(root)).forEach(q -> got.add("wrote " + q)); } if (!before.equals(outside())) got.add("new file outside"); eq(List.of(), got);
            eq("/tmp/kid.txt", callStatic(l, "p.Load", "kid")); ok(Files.exists(root.resolve("tmp/kid.txt"))); eq(null, callStatic(l, "p.Load", "sm"));
            callStatic(l, "p.Load", "outside"); ok(Guard.details().containsKey("file written: /tmp/ok.txt"));
            // asking for the own address is no network access; serialization works although Java needs a helper class for it
            compile(code, "p.Fine", "package p; public class Fine implements java.io.Serializable { public int v = 7; public static Object self() throws Exception { return ((java.net.InetAddress) Class.forName(\"java.net.InetAddress\").getMethod(\"getByName\", new Class[]{String.class}).invoke(null, new Object[]{\"localhost\"})).getHostName(); } public static Object copy() throws Exception { java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream(); new java.io.ObjectOutputStream(b).writeObject(new Fine()); return new Integer(((Fine) new java.io.ObjectInputStream(new java.io.ByteArrayInputStream(b.toByteArray())) { protected Class resolveClass(java.io.ObjectStreamClass c) throws ClassNotFoundException { return Class.forName(c.getName()); } }.readObject()).v); } }");
            UnitLoader fine = new UnitLoader(List.of(code), sim, UnitLoader.carClasses(Converter.jarFor(FW.resolve("ifs/lsd.jxe"), Path.of("out/conv")), FW)); eq("localhost", callStatic(fine, "p.Fine", "self")); eq(7, callStatic(fine, "p.Fine", "copy"));
            // only Java classes the car has
            UnitLoader car = new UnitLoader(List.of(code), sim, UnitLoader.carClasses(Converter.jarFor(FW.resolve("ifs/lsd.jxe"), Path.of("out/conv")), FW)); compile(code, "p.New", "package p; public class New { public static void nio() { java.nio.file.Paths.get(\"x\"); } public static Object old() { return new java.util.Vector(); } }");
            fails(NoClassDefFoundError.class, "java/nio/file/Paths", () -> callStatic(car, "p.New", "nio")); ok(callStatic(car, "p.New", "old") != null); ok(Guard.details().containsKey("not in the car: java.nio.file.Paths")); }
    }

    static ClassLoader audi() throws Exception { return new java.net.URLClassLoader(new java.net.URL[]{Converter.jarFor(FW.resolve("ifs/lsd.jxe"), Path.of("out/conv")).toUri().toURL()}, ClassLoader.getPlatformClassLoader()); }
    static String text(Object[] a) { StringBuilder b = new StringBuilder(); if (a != null) for (Object x : a) b.append(b.isEmpty() ? "" : ",").append(x instanceof int[] i ? Arrays.toString(i) : x != null && x.getClass().getName().startsWith("org.dsi") ? x.getClass().getSimpleName() : x); return b.toString(); }
    static Object listener(ClassLoader l, String type, List<String> heard) throws Exception { return java.lang.reflect.Proxy.newProxyInstance(l, new Class<?>[]{l.loadClass(type)}, (p, m, a) -> { if (m.getDeclaringClass() == Object.class) return m.getName().equals("equals") ? (Object) (p == a[0]) : m.getName().equals("hashCode") ? (Object) 1 : "L"; synchronized (heard) { heard.add(m.getName() + "(" + text(a) + ")" + (Thread.currentThread().getName().startsWith("car") ? "" : " WRONG THREAD")); heard.notifyAll(); } return null; }); }
    static List<String> wait(List<String> h, int n) throws Exception { long end = System.currentTimeMillis() + 2000; synchronized (h) { while (h.size() < n && System.currentTimeMillis() < end) h.wait(100); } Thread.sleep(60); synchronized (h) { return new ArrayList<>(h); } }
    static Object call(Object o, String type, ClassLoader l, String m, Object... a) throws Throwable { for (var x : l.loadClass(type).getMethods()) if (x.getName().equals(m) && x.getParameterCount() == a.length) try { return x.invoke(o, a); } catch (IllegalArgumentException e) { } throw new NoSuchMethodException(m); }

    static void sim() throws Throwable {
        ClassLoader l = audi(); Path t = temp(), f = t.resolve("a6-2016.car");
        write(f, """
            # comment
            notify DSIPowerManagement.powerManagementStateRight = POWERSTATE_ON, POWEREVENT_ONOFF
            notify DSIPowerManagement.clampSignal = ClampSignal(true,true,false,true)
            answer DSIDisplayManagement.getDisplayPower -> getDisplayPower($1, 1)
            setting 1:77 = 5
            """);
        String pm = "org.dsi.ifc.powermanagement.DSIPowerManagement", ps = "org.dsi.ifc.persistence.DSIPersistence"; int params = 0; for (var c : l.loadClass("org.dsi.ifc.powermanagement.ClampSignal").getConstructors()) params = Math.max(params, c.getParameterCount());
        String struct = "ClampSignal(" + String.join(",", Collections.nCopies(params, "true")) + ")"; write(f, read(f).replace("ClampSignal(true,true,false,true)", struct));
        CarSim car = CarSim.load(f, l); Object power = car.service(l.loadClass(pm), 0); List<String> h = new ArrayList<>(); Object L = listener(l, pm + "Listener", h);
        // subscribing sends exactly the values asked for, once, on the car's thread
        call(power, pm, l, "setNotification", new int[]{2, 4, 5}, L); eq(List.of("updatePowerManagementStateRight(1,6,1)", "updateClampSignal(ClampSignal,1)"), wait(h, 2));
        ok(car.unanswered().contains("DSIPowerManagement.childLockState (1x)"));
        call(power, pm, l, "setNotification", 5, L); eq("DSIPowerManagement.childLockState (2x)", car.unanswered().get(0));
        // settings: preset, unknown, written then read back; answers go to registered listeners only
        List<String> p = new ArrayList<>(), other = new ArrayList<>(); Object P = listener(l, ps + "Listener", p); car.listeners((n, i) -> n.equals(ps + "Listener") && i == 0 ? new Object[]{P} : new Object[0]);
        Object store = car.service(l.loadClass(ps), 0); call(store, ps, l, "readInt", 1, 77L); call(store, ps, l, "readInt", 1, 78L); call(store, ps, l, "writeInt", 1, 78L, 9); call(store, ps, l, "readInt", 1, 78L); call(store, ps, l, "readString", 1, 79L);
        eq(List.of("readInt(1,77,5,0)", "readInt(1,78,0,2)", "writeInt(1,78,0)", "readInt(1,78,9,0)", "readString(1,79,,2)"), wait(p, 5));
        // names from the package's own Constants class
        Path g = t.resolve("radio.car"); write(g, "notify DSIAMFMTuner.availability = AVAILABILITY_AVAILABLE\n"); String am = "org.dsi.ifc.radio.DSIAMFMTuner"; List<String> r = new ArrayList<>();
        try (CarSim c2 = CarSim.load(g, l)) { call(c2.service(l.loadClass(am), 0), am, l, "setNotification", 18, listener(l, am + "Listener", r)); eq(List.of("updateAvailability(2,1)"), wait(r, 1)); }
        // an answer can also change a value: subscribers hear it, and so does whoever subscribes later
        Path q = t.resolve("audio.car"); write(q, "answer DSIAudioManagement.fadeToConnection -> fadedIn($1, $2); activeConnection = $1, $2\n"); String au = "org.dsi.ifc.audio.DSIAudioManagement"; List<String> early = new ArrayList<>(), late = new ArrayList<>();
        try (CarSim c3 = CarSim.load(q, l)) { Object E = listener(l, au + "Listener", early); c3.listeners((n, i) -> new Object[]{E}); Object mgr = c3.service(l.loadClass(au), 0); int id = l.loadClass(au).getField("ATTR_ACTIVECONNECTION").getInt(null);
            call(mgr, au, l, "setNotification", id, E); call(mgr, au, l, "fadeToConnection", 7, 1); eq(List.of("fadedIn(7,1)", "updateActiveConnection(7,1,1)"), wait(early, 2)); call(mgr, au, l, "setNotification", id, listener(l, au + "Listener", late)); eq(List.of("updateActiveConnection(7,1,1)"), wait(late, 1)); }
        // some requests are only confirmed by a changed value
        Path w = t.resolve("ann.car"); write(w, "answer DSITunerAnnouncement.setFilter -> filter = $1\n"); String an = "org.dsi.ifc.radio.DSITunerAnnouncement"; List<String> f1 = new ArrayList<>();
        try (CarSim c4 = CarSim.load(w, l)) { Object A = c4.service(l.loadClass(an), 0); call(A, an, l, "setNotification", l.loadClass(an).getField("ATTR_FILTER").getInt(null), listener(l, an + "Listener", f1)); call(A, an, l, "setFilter", 4); eq(List.of("updateFilter(4,1)"), wait(f1, 1)); }
        // a program may wait for one service inside the answer of another, as navigation does with stored settings
        Path v = t.resolve("two.car"); write(v, "notify DSIPowerManagement.lastOn = LASTON_MMI_ON\nsetting 1:5 = 42\n");
        try (CarSim c5 = CarSim.load(v, l)) { List<String> got = new ArrayList<>(); Object G = listener(l, ps + "Listener", got), st5 = c5.service(l.loadClass(ps), 0); c5.listeners((n, i) -> n.equals(ps + "Listener") ? new Object[]{G} : new Object[0]); boolean[] inside = {false};
            Object W = java.lang.reflect.Proxy.newProxyInstance(l, new Class<?>[]{l.loadClass(pm + "Listener")}, (x, m, a) -> { if (m.getDeclaringClass() == Object.class) return m.getName().equals("equals") ? (Object) (x == a[0]) : (Object) 1; call(st5, ps, l, "readInt", 1, 5L); inside[0] = wait(got, 1).size() == 1; synchronized (inside) { inside.notifyAll(); } return null; });
            call(c5.service(l.loadClass(pm), 0), pm, l, "setNotification", l.loadClass(pm).getField("ATTR_LASTON").getInt(null), W); synchronized (inside) { if (!inside[0]) inside.wait(3000); } ok(inside[0]); }
        // a value changed just before someone subscribes is the last thing they hear
        Path o = t.resolve("order.car"); write(o, "notify DSITunerAnnouncement.filter = 0\nanswer DSITunerAnnouncement.setFilter -> filter = $1\n");
        for (int k = 0; k < 150; k++) try (CarSim c6 = CarSim.load(o, l)) { Object A = c6.service(l.loadClass(an), 0); List<String> z = new ArrayList<>(); call(A, an, l, "setFilter", 4); call(A, an, l, "setNotification", 1, listener(l, an + "Listener", z)); long end = System.currentTimeMillis() + 1000; while (System.currentTimeMillis() < end) { synchronized (z) { if (!z.isEmpty()) break; } Thread.onSpinWait(); } Thread.sleep(1); synchronized (z) { eq("updateFilter(4,1)", z.get(z.size() - 1)); } }
        // an amplifier adds up steps and stays within its range
        Path am2 = t.resolve("amp.car"); write(am2, "notify DSISound.bassRange = -9, 9\nnotify DSISound.bass = CL_ENT_AMP_TUNER_FM, 1, 3\nanswer DSISound.increaseBass -> bass = $1, $2, now+$3\nanswer DSISound.decreaseBass -> bass = $1, $2, now-$3\nanswer DSISound.increaseTreble -> treble = $1, $2, now+$3\n"); String so = "org.dsi.ifc.audio.DSISound";
        try (CarSim c7 = CarSim.load(am2, l)) { List<String> q7 = new ArrayList<>(); Object D = c7.service(l.loadClass(so), 0); call(D, so, l, "setNotification", new int[]{l.loadClass(so).getField("ATTR_BASS").getInt(null), l.loadClass(so).getField("ATTR_TREBLE").getInt(null)}, listener(l, so + "Listener", q7)); wait(q7, 1);
            call(D, so, l, "increaseBass", 12, 1, (short) 4); call(D, so, l, "increaseBass", 12, 1, (short) 5); call(D, so, l, "decreaseBass", 12, 1, (short) 30); call(D, so, l, "increaseTreble", 12, 1, (short) 2); eq(List.of("updateBass(12,1,3,1)", "updateBass(12,1,7,1)", "updateBass(12,1,9,1)", "updateBass(12,1,-9,1)", "updateTreble(12,1,2,1)"), wait(q7, 5)); }
        // the real car file: surround and values that are set directly stay within their ranges too
        try (CarSim c8 = CarSim.load(Path.of("car/a6-2016.car"), l)) { List<String> q8 = new ArrayList<>(); Object D = c8.service(l.loadClass(so), 0); call(D, so, l, "setNotification", new int[]{l.loadClass(so).getField("ATTR_SURROUNDLEVEL").getInt(null), l.loadClass(so).getField("ATTR_BASS").getInt(null)}, listener(l, so + "Listener", q8)); wait(q8, 2);
            call(D, so, l, "increaseSurroundLevel", 12, 1, (short) 30); call(D, so, l, "decreaseSurroundLevel", 12, 1, (short) 90); call(D, so, l, "setBass", 12, 1, (short) 50); call(D, so, l, "setBass", 12, 1, (short) -4); eq(List.of("updateSurroundLevel(12,1,9,1)", "updateSurroundLevel(12,1,0,1)", "updateBass(12,1,9,1)", "updateBass(12,1,-4,1)"), wait(q8, 6).subList(2, 6)); }
        write(am2, "# first line\nnotify DSISound.bass = 1, 1, now+$1\n"); fails(EmuException.class, "amp.car line 2", () -> CarSim.load(am2, l));
        // equipment: which car menus exist, with Audi's names, stored where the car stores it; and settings that nobody stored are named
        Path eq = t.resolve("equip.car"); write(eq, "carmenu ACC = 5\ncarmenu EFFICIENCY_ASSIST = 1\ncarmenu HUD = 0\n");
        try (CarSim c9 = CarSim.load(eq, l)) { List<byte[]> got9 = new ArrayList<>(); Object B = java.lang.reflect.Proxy.newProxyInstance(l, new Class<?>[]{l.loadClass(ps + "Listener")}, (x, m, a) -> { if (m.getDeclaringClass() == Object.class) return m.getName().equals("equals") ? (Object) (x == a[0]) : (Object) 1; synchronized (got9) { if (m.getName().equals("readBuffer")) got9.add((byte[]) a[2]); got9.notifyAll(); } return null; }); c9.listeners((n, i) -> n.equals(ps + "Listener") ? new Object[]{B} : new Object[0]);
            Object st9 = c9.service(l.loadClass(ps), 0); call(st9, ps, l, "readBuffer", 28442848, 101L); call(st9, ps, l, "readBuffer", 28442848, 4711L); long end = System.currentTimeMillis() + 2000; synchronized (got9) { while (got9.size() < 2 && System.currentTimeMillis() < end) got9.wait(100); } eq(56, got9.get(0).length); eq((byte) 5, got9.get(0)[0]); eq((byte) 1, got9.get(0)[55]); eq((byte) 0, got9.get(0)[22]); eq((byte) 0, got9.get(0)[1]); eq(0, got9.get(1).length); ok(Guard.details().containsKey("setting not stored: 28442848:4711 (buffer)")); }
        write(eq, "# x\ncarmenu NO_SUCH = 5\n"); fails(EmuException.class, "equip.car line 2", () -> CarSim.load(eq, l)); write(eq, "carmenu ACC = 300\n"); fails(EmuException.class, "0 to 15", () -> CarSim.load(eq, l));
        // a simple control unit: offers everything, values off, keeps and reports what is set; an explicit line wins
        Path un = t.resolve("unit.car"); write(un, "unit DSICarLight\nnotify DSICarLight.extLightSwitchOnSensitivity = 7\n"); String li2 = "org.dsi.ifc.carlight.DSICarLight";
        try (CarSim c10 = CarSim.load(un, l)) { List<Object[]> got10 = new ArrayList<>(); Object B = java.lang.reflect.Proxy.newProxyInstance(l, new Class<?>[]{l.loadClass(li2 + "Listener")}, (x, m, a) -> { if (m.getDeclaringClass() == Object.class) return m.getName().equals("equals") ? (Object) (x == a[0]) : (Object) 1; synchronized (got10) { got10.add(new Object[]{m.getName(), a}); got10.notifyAll(); } return null; });
            Class<?> cl = l.loadClass(li2); Object u10 = c10.service(cl, 0); call(u10, li2, l, "setNotification", new int[]{cl.getField("ATTR_EXTLIGHTVIEWOPTIONS").getInt(null), cl.getField("ATTR_EXTLIGHTSWITCHONSENSITIVITY").getInt(null), cl.getField("ATTR_EXTLIGHTTOURIST").getInt(null)}, B); call(u10, li2, l, "setExtLightTourist", true); call(u10, li2, l, "setExtLightSetFactoryDefault");
            long end = System.currentTimeMillis() + 2000; synchronized (got10) { while (got10.size() < 4 && System.currentTimeMillis() < end) got10.wait(100); } eq(4, got10.size()); Object vo = ((Object[]) got10.get(0)[1])[0], home = vo.getClass().getField("comingHome").get(vo), cfg = vo.getClass().getField("extLightConfig").get(vo); eq("updateExtLightViewOptions", got10.get(0)[0]); eq(2, home.getClass().getField("state").getInt(home)); eq(0, home.getClass().getField("reason").getInt(home)); ok(cfg != null);
            eq(7, ((Object[]) got10.get(1)[1])[0]); eq("updateExtLightTourist", got10.get(2)[0]); eq(false, ((Object[]) got10.get(2)[1])[0]); eq("updateExtLightTourist", got10.get(3)[0]); eq(true, ((Object[]) got10.get(3)[1])[0]); eq(1, ((Object[]) got10.get(3)[1])[1]); ok(c10.unanswered().toString().contains("setExtLightSetFactoryDefault")); ok(Guard.details().containsKey("assumed: DSICarLight is a simple control unit that offers everything")); }
        // what this car does not have is taken out of the offer; a name the control unit does not know is refused
        write(un, "unit DSICarLight without comingHome, dayLight\n"); try (CarSim c13 = CarSim.load(un, l)) { List<Object[]> got13 = new ArrayList<>(); Object B = java.lang.reflect.Proxy.newProxyInstance(l, new Class<?>[]{l.loadClass(li2 + "Listener")}, (x, m, a) -> { if (m.getDeclaringClass() == Object.class) return m.getName().equals("equals") ? (Object) (x == a[0]) : (Object) 1; synchronized (got13) { got13.add(a); got13.notifyAll(); } return null; });
            Class<?> k13 = l.loadClass(li2); call(c13.service(k13, 0), li2, l, "setNotification", new int[]{k13.getField("ATTR_EXTLIGHTVIEWOPTIONS").getInt(null)}, B); long e13 = System.currentTimeMillis() + 2000; synchronized (got13) { while (got13.isEmpty() && System.currentTimeMillis() < e13) got13.wait(100); } Object v13 = got13.get(0)[0], h13 = v13.getClass().getField("comingHome").get(v13), o13 = v13.getClass().getField("leavingHome").get(v13); eq(0, h13.getClass().getField("state").getInt(h13)); eq(2, o13.getClass().getField("state").getInt(o13)); }
        write(un, "unit DSICarLight without comingHomme\n"); fails(EmuException.class, "comingHomme", () -> CarSim.load(un, l));
        // a value that does not fit and a $ in the wrong place are refused with the line
        write(un, "\nnotify DSISound.volume = 1, 1, 70000\n"); fails(EmuException.class, "unit.car line 2", () -> CarSim.load(un, l)); write(un, "answer DSIWLAN.setRole -> profile = Profile($1, \"x\", [], 0, true, \"x\", 1, 1, true, 6)\n"); try (CarSim c14 = CarSim.load(un, l)) { List<String> hp = new ArrayList<>(); Object u = c14.service(l.loadClass("org.dsi.ifc.networking.DSIWLAN"), 0); call(u, "org.dsi.ifc.networking.DSIWLAN", l, "setNotification", l.loadClass("org.dsi.ifc.networking.DSIWLAN").getField("ATTR_PROFILE").getInt(null), listener(l, "org.dsi.ifc.networking.DSIWLANListener", hp)); call(u, "org.dsi.ifc.networking.DSIWLAN", l, "setRole", 2); eq(List.of("updateProfile(Profile,1)"), wait(hp, 1)); }
        write(un, "answer DSIWLAN.setRole -> profile = Profile($2, \"x\", [], 0, true, \"x\", 1, 1, true, 6)\n"); fails(EmuException.class, "unit.car line 1", () -> CarSim.load(un, l));
        write(un, "unit DSINoSuch\n"); fails(EmuException.class, "unit.car line 1", () -> CarSim.load(un, l));
        // two of Audi's packages have a structure of this name; the service decides which one is meant
        Path tw = t.resolve("twin.car"); write(tw, "notify DSIMobileEquipment.activationState = ActivationStateStruct(ACTIVATIONSTATE_NOT_ATTACHED, PHONEMODULESTATE_ON, 0, 0, \"\")\n"); String me = "org.dsi.ifc.telephoneng.DSIMobileEquipment"; List<String> hm = new ArrayList<>();
        try (CarSim c11 = CarSim.load(tw, l)) { call(c11.service(l.loadClass(me), 1), me, l, "setNotification", l.loadClass(me).getField("ATTR_ACTIVATIONSTATE").getInt(null), listener(l, me + "Listener", hm)); eq(List.of("updateActivationState(ActivationStateStruct,1)"), wait(hm, 1)); }
        // on/off can be kept as a number, and "now+0" repeats a value as it is
        Path sw = t.resolve("switch.car"); write(sw, "notify DSIWLAN.rFActive = 0\nanswer DSIWLAN.setRFActive -> rFActive = $1\nnotify DSISound.volumeRange = 0, 60\nnotify DSISound.volume = 1, 1, 20\nanswer DSISound.setVolume -> volume = $1, $2, now=$3\nanswer DSISound.getVolume -> volume = $1, $2, now+0\n"); String wl = "org.dsi.ifc.networking.DSIWLAN", sd = "org.dsi.ifc.audio.DSISound"; List<String> hw = new ArrayList<>(), hs = new ArrayList<>();
        try (CarSim c12 = CarSim.load(sw, l)) { Object u = c12.service(l.loadClass(wl), 0), vs = c12.service(l.loadClass(sd), 0); call(u, wl, l, "setNotification", l.loadClass(wl).getField("ATTR_RFACTIVE").getInt(null), listener(l, wl + "Listener", hw)); call(u, wl, l, "setRFActive", true); call(u, wl, l, "setRFActive", false); eq(List.of("updateRFActive(0,1)", "updateRFActive(1,1)", "updateRFActive(0,1)"), wait(hw, 3));
            call(vs, sd, l, "setNotification", l.loadClass(sd).getField("ATTR_VOLUME").getInt(null), listener(l, sd + "Listener", hs)); call(vs, sd, l, "setVolume", 1, 1, (short) 33); call(vs, sd, l, "getVolume", 1, 1); eq(List.of("updateVolume(1,1,20,1)", "updateVolume(1,1,33,1)", "updateVolume(1,1,33,1)"), wait(hs, 3)); }
        // no rule: silence, but it is listed
        List<String> none = new ArrayList<>(); car.listeners((n, i) -> new Object[]{}); call(power, pm, l, "clearNotification", 5, L); eq(2, wait(h, 9).size());
        for (String[] bad : new String[][]{{"notify DSINoSuch.x = 1", "DSINoSuch"}, {"notify DSIPowerManagement.nothing = 1", "nothing"}, {"notify DSIPowerManagement.lastOn = 1, 2", "1 value"}, {"notify DSIPowerManagement.lastOn = LASTON_WRONG", "LASTON_WRONG"}, {"answer DSIDisplayManagement.noCall -> getDisplayPower(1,1)", "noCall"}, {"option X = 1", "option"}, {"hello", "hello"}}) {
            write(f, "# first line\n" + bad[0] + "\n"); fails(EmuException.class, "a6-2016.car line 2", () -> CarSim.load(f, l)); fails(EmuException.class, bad[1], () -> CarSim.load(f, l)); }
        car.close();
    }

    static Set<String> outside() throws Exception { Set<String> r = new TreeSet<>(); for (Path d : new Path[]{Path.of("").toAbsolutePath().getRoot(), Path.of("").toAbsolutePath(), Path.of("").toAbsolutePath().getParent()}) try (var s = Files.list(d)) { s.map(Path::toString).filter(x -> !x.endsWith("units")).forEach(r::add); } return r; }
    static void boot() throws Throwable {
        Set<String> before = outside(); Starter s = Starter.start(new Starter.Options(FW, "test-boot", Path.of("car/a6-2016.car"), 30));
        long end = System.currentTimeMillis() + 30_000; while (s.state() != Starter.State.RUNNING && s.state() != Starter.State.FAILED && System.currentTimeMillis() < end) Thread.sleep(100);
        System.out.println("state " + s.state() + ", waiting for " + s.waitingFor() + ", screen " + s.screenId() + ", errors " + s.errors()); System.out.println("unanswered " + s.unanswered());
        eq(Starter.State.RUNNING, s.state()); ok(s.screenId() > 0); eq(List.of(), s.errors()); System.out.println("exceptions " + s.exceptions()); ok(s.exceptions().stream().anyMatch(x -> x.contains("de.eso.vcard")));      // needs Audi's communication agent, which the emulator does not have
        int lit = 0; var i = hgpc.Hwg.screen; for (int y = 0; y < 480; y += 4) for (int x = 0; x < 800; x += 4) if ((i.getRGB(x, y) >> 8 & 255) > 90) lit++; ok(lit > 60); javax.imageio.ImageIO.write(i, "png", new java.io.File(".work/boot.png"));
        for (int n = 0; n < 60 && s.screenId() != 10024; n++) Thread.sleep(100); eq(10024, s.screenId()); ok(Layer3D.menu(s) == null); ok(Console.status(s).startsWith("Running")); ok(Console.counts(s).matches("\\d+ questions to the car unanswered, \\d+ faults reported by Audi's software, \\d+ accesses blocked")); ok(Console.counts(s).length() < 110); ok(Guard.counts().get("not applied") >= 1); ok(Guard.counts().get("assumed") >= 4);
        // the 3D main menu as a list, from Audi's own data
        s.call(s.hmi(), "de.audi.atip.hmi.HMIService", "fireSMEvent", 0, 1400); for (int n = 0; n < 40 && s.screenId() != 1; n++) Thread.sleep(100); Thread.sleep(300); eq(1, s.screenId()); eq("mainGroupsWizard", s.screenName());
        Layer3D.Menu m = Layer3D.menu(s); eq(List.of("Car", "Telephone", "Navigation", "Media", "Radio", "Tone"), m.names()); eq("Radio", m.names().get(m.selected())); eq(List.of(), s.errors());
        // Audi's software writes the labels itself; what stands in for the 3D pictures must leave them room
        java.awt.image.BufferedImage back = new java.awt.image.BufferedImage(800, 480, 1); Layer3D.paint(back.createGraphics(), m, new java.awt.Font("Dialog", 0, 15)); int used = 0; for (int y = 85; y < 310; y++) for (int x = 40; x < 760; x++) if ((back.getRGB(x, y) & 0xffffff) != 0) used++; eq(0, used);
        int text = 0; for (int y = 85; y < 310; y++) for (int x = 40; x < 760; x++) if ((hgpc.Hwg.screen.getRGB(x, y) >> 8 & 255) > 150) text++; ok(text > 500);
        eq(before, outside()); s.close();
    }

    static Starter running(String unit) throws Exception { Starter s = Starter.start(new Starter.Options(FW, unit, Path.of("car/a6-2016.car"), 30)); for (int i = 0; i < 350 && s.state() != Starter.State.RUNNING; i++) Thread.sleep(100); eq(Starter.State.RUNNING, s.state()); until(s, 10024); return s; }
    static void until(Starter s, int screen) throws Exception { for (int i = 0; i < 60 && s.screenId() != screen; i++) Thread.sleep(50); eq(screen, s.screenId()); }
    static String selected(Starter s) { Layer3D.Menu m = Layer3D.menu(s); return m == null || m.selected() < 0 ? "" : m.names().get(m.selected()); }
    static void selects(Starter s, String name) throws Exception { for (int i = 0; i < 40 && !selected(s).equals(name); i++) Thread.sleep(50); eq(name, selected(s)); }

    static java.awt.Component named(java.awt.Container c, String name) { for (java.awt.Component x : c.getComponents()) { if (name.equals(x.getName())) return x; if (x instanceof java.awt.Container k) { java.awt.Component y = named(k, name); if (y != null) return y; } } return null; }
    static void layout(java.awt.Container c) { c.doLayout(); for (java.awt.Component x : c.getComponents()) if (x instanceof java.awt.Container k) layout(k); }
    static void onScreen(Act a) throws Throwable { Throwable[] t = {null}; javax.swing.SwingUtilities.invokeAndWait(() -> { try { a.run(); } catch (Throwable x) { t[0] = x; } }); if (t[0] != null) throw t[0]; }
    static void mouse(java.awt.Component c, int id, int x, int y) throws Throwable { onScreen(() -> c.dispatchEvent(new java.awt.event.MouseEvent(c, id, System.currentTimeMillis(), 0, x, y, 1, false, java.awt.event.MouseEvent.BUTTON1))); }
    static void click(java.awt.Component c, int x, int y) throws Throwable { mouse(c, java.awt.event.MouseEvent.MOUSE_PRESSED, x, y); Thread.sleep(60); mouse(c, java.awt.event.MouseEvent.MOUSE_RELEASED, x, y); }
/** without a window on the desktop nothing has the keyboard, so the listeners are called directly */
    static void type(java.awt.Component c, int code, boolean down) throws Throwable { onScreen(() -> { var e = new java.awt.event.KeyEvent(c, down ? java.awt.event.KeyEvent.KEY_PRESSED : java.awt.event.KeyEvent.KEY_RELEASED, System.currentTimeMillis(), 0, code, java.awt.event.KeyEvent.CHAR_UNDEFINED); for (var k : c.getKeyListeners()) if (down) k.keyPressed(e); else k.keyReleased(e); }); }

    /** what stands in for the 3D engine: reports in order, and says which views it only pretended to show */
    static void engine() throws Throwable {
        Path jar = Converter.jarFor(FW.resolve("ifs/lsd.jxe"), Path.of("out/conv")); UnitPaths.set(temp()); UnitLoader l = new UnitLoader(List.of(jar), StandIns.folderFor(jar), UnitLoader.carClasses(jar, FW)); String pk = "de.audi.tghu.hmi.view.mibhigh.integration3d.", ie = pk + "interfaces.IEngine3D"; List<String> faults = Collections.synchronizedList(new ArrayList<>()); Guard.onFault = faults::add;
        Object e = l.loadClass(pk + "DummyEngine3D").getConstructor().newInstance(); List<String> h = Collections.synchronizedList(new ArrayList<>()); Object L = java.lang.reflect.Proxy.newProxyInstance(l, new Class<?>[]{l.loadClass(pk + "interfaces.IEngine3DListener")}, (x, m, a) -> { if (m.getDeclaringClass() == Object.class) return 1; h.add(m.getName() + (a == null ? "" : " " + a[0])); if (h.size() % 7 == 0) Thread.sleep(1); return null; });
        call(e, ie, l, "registerEngineListener", L); List<String> want = new ArrayList<>(); for (int i = 0; i < 200; i++) { int v = i % 2 == 0 ? 1 : 60207; call(e, ie, l, "enterView", v); call(e, ie, l, "startRendering", true); want.add("renderingStarted " + v); want.add("screenTransitionFinished " + v); }
        for (int i = 0; i < 100 && h.size() < 400; i++) Thread.sleep(20); eq(want, new ArrayList<>(h)); eq(List.of(), faults); ok(Guard.details().containsKey("3D view not drawn: 1"));
        call(e, ie, l, "enterView", 987654); call(e, ie, l, "startRendering", true); for (int i = 0; i < 50 && h.size() < 402; i++) Thread.sleep(20); eq(402, h.size()); eq(1, faults.size()); ok(faults.get(0).contains("987654")); ok(faults.get(0).contains("60207"));
    }

    /** the window's own buttons, mouse and keyboard, without the car's software: exactly what is sent to the key panel */
    static void console() throws Throwable {
        ClassLoader l = audi(); Path f = temp().resolve("empty.car"); write(f, ""); String kp = "org.dsi.ifc.keypanel.DSIKeyPanel"; int[] restarts = {0};
        try (CarSim c = CarSim.load(f, l)) { List<String> h = new ArrayList<>(); call(c.service(l.loadClass(kp), 0), kp, l, "setNotification", new int[]{23, 25}, listener(l, kp + "Listener", h)); Keys k = new Keys(c); Console w = new Console(() -> k, () -> restarts[0]++);
            onScreen(() -> { w.setSize(w.getPreferredSize()); layout(w); }); java.awt.Component v = named(w, "screen"); eq(800, v.getWidth()); eq(480, v.getHeight());
            String[][] want = {{"BACK", "13"}, {"MENU", "78"}, {"TONE", "86"}, {"RADIO", "15"}, {"MEDIA", "1"}, {"TEL", "3"}, {"NAV", "4"}, {"CAR", "6"}, {"KNOB", "16"}}; for (String[] b : want) { h.clear(); java.awt.Component x = named(w, b[0]); if (x == null) throw new AssertionError("no button " + b[0]); ok(!x.isFocusable()); click(x, x.getWidth() / 2, x.getHeight() / 2); eq(List.of("updateKey2(1," + b[1] + ",1,0,1)", "updateKey2(1," + b[1] + ",0,0,1)"), wait(h, 2)); }
            int[][] corner = {{20, 20, 8}, {780, 20, 11}, {20, 415, 9}, {780, 415, 12}}; for (int[] p : corner) { h.clear(); click(v, p[0], p[1]); eq(List.of("updateKey2(1," + p[2] + ",1,0,1)", "updateKey2(1," + p[2] + ",0,0,1)"), wait(h, 2)); }
            h.clear(); click(v, 400, 240); eq(List.of(), wait(h, 1));      // the middle of the screen is no key
            // a held key: Windows repeats it, the car's panel does not; after a second it counts as a long press
            h.clear(); for (int i = 0; i < 24; i++) { type(v, java.awt.event.KeyEvent.VK_ENTER, true); Thread.sleep(50); } type(v, java.awt.event.KeyEvent.VK_ENTER, false); eq(List.of("updateKey2(1,16,1,0,1)", "updateKey2(1,16,3,0,1)", "updateKey2(1,16,0,0,1)"), wait(h, 3));
            int[][] keyboard = {{java.awt.event.KeyEvent.VK_BACK_SPACE, 13}, {java.awt.event.KeyEvent.VK_ESCAPE, 13}, {java.awt.event.KeyEvent.VK_M, 78}, {java.awt.event.KeyEvent.VK_1, 8}, {java.awt.event.KeyEvent.VK_2, 11}, {java.awt.event.KeyEvent.VK_3, 9}, {java.awt.event.KeyEvent.VK_4, 12}}; for (int[] p : keyboard) { h.clear(); type(v, p[0], true); type(v, p[0], false); eq(List.of("updateKey2(1," + p[1] + ",1,0,1)", "updateKey2(1," + p[1] + ",0,0,1)"), wait(h, 2)); }
            h.clear(); type(v, java.awt.event.KeyEvent.VK_RIGHT, true); type(v, java.awt.event.KeyEvent.VK_LEFT, true); onScreen(() -> v.dispatchEvent(new java.awt.event.MouseWheelEvent(v, java.awt.event.MouseEvent.MOUSE_WHEEL, 0, 0, 400, 200, 0, false, 0, 1, 2))); java.awt.Component kn = named(w, "KNOB"); onScreen(() -> kn.dispatchEvent(new java.awt.event.MouseWheelEvent(kn, java.awt.event.MouseEvent.MOUSE_WHEEL, 0, 0, 5, 5, 0, false, 0, 1, -1))); java.awt.Component lt = named(w, "LEFT"), rt = named(w, "RIGHT"); click(lt, 5, 5); click(rt, 5, 5);
            // wheel towards the user = knob to the left: down in a list, lower on a dial
            eq(List.of("updateEncoder2(1,16,1,0,1)", "updateEncoder2(1,16,-1,0,1)", "updateEncoder2(1,16,-2,0,1)", "updateEncoder2(1,16,1,0,1)", "updateEncoder2(1,16,-1,0,1)", "updateEncoder2(1,16,1,0,1)"), wait(h, 6)); h.clear(); type(v, java.awt.event.KeyEvent.VK_DOWN, true); type(v, java.awt.event.KeyEvent.VK_UP, true); eq(List.of("updateEncoder2(1,16,-1,0,1)", "updateEncoder2(1,16,1,0,1)"), wait(h, 2));
            // the window loses the keyboard while a key is down: the key must not stay pressed
            h.clear(); type(v, java.awt.event.KeyEvent.VK_ENTER, true); onScreen(() -> { for (var x : v.getFocusListeners()) x.focusLost(new java.awt.event.FocusEvent(v, java.awt.event.FocusEvent.FOCUS_LOST)); }); eq(List.of("updateKey2(1,16,1,0,1)", "updateKey2(1,16,0,0,1)"), wait(h, 2)); type(v, java.awt.event.KeyEvent.VK_ENTER, false); eq(2, wait(h, 3).size());
            // the window loses the mouse while a key is down, with or without a word from Windows: one release for each press, and the next click counts
            java.awt.Component rd = named(w, "RADIO"); Act lost = () -> onScreen(() -> { for (var x : v.getFocusListeners()) x.focusLost(new java.awt.event.FocusEvent(v, java.awt.event.FocusEvent.FOCUS_LOST)); }); String D = "updateKey2(1,15,1,0,1)", U = "updateKey2(1,15,0,0,1)", cD = "updateKey2(1,8,1,0,1)", cU = "updateKey2(1,8,0,0,1)"; int down = java.awt.event.MouseEvent.MOUSE_PRESSED;
            h.clear(); mouse(rd, down, 5, 5); lost.run(); eq(List.of(D, U), wait(h, 2)); click(rd, 5, 5); eq(List.of(D, U, D, U), wait(h, 4));
            h.clear(); mouse(v, down, 20, 20); lost.run(); eq(List.of(cD, cU), wait(h, 2)); click(v, 20, 20); eq(List.of(cD, cU, cD, cU), wait(h, 4));
            h.clear(); mouse(rd, down, 5, 5); click(rd, 5, 5); eq(List.of(D, U, D, U), wait(h, 4)); h.clear(); mouse(v, down, 20, 20); click(v, 20, 20); eq(List.of(cD, cU, cD, cU), wait(h, 4));
            h.clear(); mouse(rd, down, 5, 5); mouse(v, down, 20, 20); lost.run(); eq(List.of(D, cD, U, cU), wait(h, 4).stream().sorted(Comparator.comparing(x -> x.contains(",0,0,1)"))).toList());
            ok(!named(w, "restart").isFocusable()); eq(0, restarts[0]); }
    }
    /** the whole way: window, simulated panel, Audi's software; and a software that has stopped reacting */
    static void window() throws Throwable {
        Starter s = running("test-window"); Console w = new Console(s::keys, () -> { }); onScreen(() -> { w.setSize(w.getPreferredSize()); layout(w); }); java.awt.Component v = named(w, "screen"), t = named(w, "TONE"), b = named(w, "BACK");
        click(t, 5, 5); until(s, 100038); Thread.sleep(400); for (int i = 0; i < 3; i++) { type(v, java.awt.event.KeyEvent.VK_RIGHT, true); Thread.sleep(400); } type(v, java.awt.event.KeyEvent.VK_ENTER, true); type(v, java.awt.event.KeyEvent.VK_ENTER, false); until(s, 100003); Thread.sleep(400); click(b, 5, 5); until(s, 100038);
        w.picture(hgpc.Hwg.screen); onScreen(() -> w.show(s)); java.awt.image.BufferedImage i = new java.awt.image.BufferedImage(w.getWidth(), w.getHeight(), 1); onScreen(() -> w.paint(i.createGraphics())); javax.imageio.ImageIO.write(i, "png", new java.io.File(".work/window.png")); ok(Console.status(s).startsWith("Running")); ok(!s.frozen());
        Object d = s.call(s.hmi(), "de.audi.atip.hmi.HMIService", "getEventDispatcher"); boolean[] go = {false}; Runnable stall = () -> { synchronized (go) { while (!go[0]) try { go.wait(); } catch (InterruptedException e) { } } };
        s.call(d, "de.audi.atip.hmi.event.EventDispatcher", "postEvent", stallEvent(s, stall)); long t0 = System.currentTimeMillis(); while (!s.frozen() && System.currentTimeMillis() - t0 < 9000) Thread.sleep(50); ok(s.frozen()); ok(System.currentTimeMillis() - t0 > 4000); ok(Console.status(s).contains("not reacting"));
        String[] said = {null}; synchronized (s.loader()) { Thread q = new Thread(() -> { String t1 = Console.status(s); s.keys().tap(Keys.Key.TONE); said[0] = t1; }); q.setDaemon(true); q.start(); q.join(1500); } ok(said[0] != null); ok(said[0].contains("toneMainWizardC7PA")); synchronized (go) { go[0] = true; go.notifyAll(); } for (int n = 0; n < 20 && s.frozen(); n++) Thread.sleep(50); ok(!s.frozen()); s.close();
    }
    static Object stallEvent(Starter s, Runnable r) throws Throwable { for (var k : s.loader().loadClass("de.audi.atip.hmi.event.RunnableEvent").getConstructors()) { Object[] a = new Object[k.getParameterCount()]; for (int i = 0; i < a.length; i++) a[i] = k.getParameterTypes()[i] == Runnable.class ? r : k.getParameterTypes()[i] == String.class ? "stall" : k.getParameterTypes()[i] == int.class ? (Object) 0 : null; return k.newInstance(a); } return null; }

    /** every app key leads to the app's normal first screen, as in a car without a phone, a disc or a route */
    static void apps() throws Throwable {
        Starter s = running("test-apps"); Walk w = new Walk(new Walk.Live(s), Path.of("walk/leave-out.txt")); eq(60138, w.begin("CAR", 30).id());      // not "Please wait"
        w = new Walk(new Walk.Live(s), Path.of("walk/leave-out.txt")); w.area("CAR", 0); ok(!w.finished()); w.key(Keys.Key.RADIO); w.settle(); Object[][] want = {{Keys.Key.CAR, 60138}, {Keys.Key.MEDIA, 20211}, {Keys.Key.TEL, 30021}, {Keys.Key.NAV, 40149}, {Keys.Key.TONE, 100038}, {Keys.Key.RADIO, 10024}, {Keys.Key.MENU, 1}, {Keys.Key.SK_NE, 110024}}; List<String> bad = new ArrayList<>();
        for (Object[] x : want) { w.key((Keys.Key) x[0]); for (int i = 0; i < 100 && s.screenId() != (Integer) x[1]; i++) Thread.sleep(100); Page p = w.settle(); System.out.println(x[0] + " " + p); if (p.id() != (Integer) x[1]) bad.add(x[0] + " shows " + p.id() + " " + p.name() + " instead of " + x[1]); if (!s.errors().isEmpty()) bad.add(x[0] + ": " + s.errors()); if (x[0] == Keys.Key.CAR) { w.key(Keys.Key.SK_SW); eq(List.of("Vehicle settings", "Driver assistance", "AC", "Service & control"), names(w.settle())); } }
        // Audi's other two menu types: the points of interest and the route
        w.key(Keys.Key.NAV); w.settle(); w.key(Keys.Key.SK_NW); Page rp = w.settle(); System.out.println("Route " + rp); eq(Page.Kind.LIST, rp.kind()); ok(names(rp).contains("Route list (grey)")); Page r2 = w.select(names(rp).indexOf("Route list (grey)")); eq("Route list (grey)", names(r2).get(r2.selected()));
        w.key(Keys.Key.SK_SW); Page po = w.settle(); w.select(names(po).indexOf("POIs")); w.key(Keys.Key.KNOB); Page pl = w.settle(); System.out.println("POIs " + pl); eq(List.of("Search area", "Find entry", "More categories"), names(pl)); eq(0, pl.selected()); eq(2, w.select(2).selected());
        // what waits for the navigation program does not lock the keys: an address can be opened and left again, and so can the list of points of interest
        w.key(Keys.Key.NAV); w.settle(); w.key(Keys.Key.SK_SW); Page d = w.settle(); w.select(d.entries().indexOf(new Page.Entry("Address", true))); w.key(Keys.Key.KNOB); Page ad = w.settle(); System.out.println("Address " + ad); if (ad.id() == d.id()) bad.add("Address does not open");
        w.key(Keys.Key.NAV); w.settle(); w.key(Keys.Key.SK_SE); Page n = w.settle(); w.select(names(n).indexOf("Map POIs")); w.key(Keys.Key.KNOB); Page mp = w.settle(); System.out.println("Map POIs " + mp); if (mp.id() == n.id()) bad.add("Map POIs does not open");
        eq(List.of(), bad); s.close();
    }
    static List<String> names(Page p) { return p.entries().stream().map(e -> e.text() + (e.enabled() ? "" : " (grey)")).toList(); }
    /** what the walk sees on a screen, and how it judges what a key did */
    static void page() throws Throwable {
        Page a = new Page(1, "a", "A", Page.Kind.LIST, List.of(new Page.Entry("One", true), new Page.Entry("Two", false)), 0, Map.of()), a2 = new Page(1, "a", "A", Page.Kind.LIST, List.of(new Page.Entry("One: on", true), new Page.Entry("Two", false)), 0, Map.of()), b = new Page(2, "b", "B", Page.Kind.NOTE, List.of(), -1, Map.of());
        eq(Walk.Result.OPENS, Walk.judge(a, b, true, List.of(), false, true)); eq(Walk.Result.CHANGES, Walk.judge(a, a2, true, List.of(), false, true)); eq(Walk.Result.CHANGES, Walk.judge(a, a, true, List.of(), false, true)); eq(Walk.Result.SAME, Walk.judge(a, a, false, List.of(), false, true)); eq(Walk.Result.GREY, Walk.judge(a, a, false, List.of(), false, false));
        eq(Walk.Result.OPENS, Walk.judge(a, b, true, List.of(), false, false)); eq(Walk.Result.FAULT, Walk.judge(a, b, true, List.of("x"), false, true)); eq(Walk.Result.FAULT, Walk.judge(a, a, false, List.of("x"), false, false)); eq(Walk.Result.FROZEN, Walk.judge(a, a, false, List.of("x"), true, true));
        Starter s = running("test-page"); Walk w = new Walk(new Walk.Live(s), Path.of("walk/leave-out.txt"));
        Page fm = w.settle(); eq(Page.Kind.LIST, fm.kind()); eq(List.of("Demo FM 1", "Demo FM 2"), names(fm)); eq(0, fm.selected()); eq(Map.of(Keys.Key.SK_NW, "Presets", Keys.Key.SK_NE, "Band", Keys.Key.SK_SW, "Controls", Keys.Key.SK_SE, "Settings"), fm.soft());
        w.key(Keys.Key.TONE); Page t = w.settle(); eq(Page.Kind.RING, t.kind()); eq(List.of("Systems", "Bass", "Treble", "Balance/ Fader", "AudioPilot", "Surround"), names(t)); eq("AudioPilot", t.entries().get(t.selected()).text()); eq("Tone", t.title()); eq(Map.of(), t.soft()); eq(1, w.select(1).selected()); w.key(Keys.Key.KNOB); Page bass = w.settle(); eq(100003, bass.id()); eq(Page.Kind.DIAL, bass.kind());
        w.key(Keys.Key.MENU); eq(Page.Kind.RING, w.settle().kind()); w.key(Keys.Key.SK_NE); Page m = w.settle(); eq(List.of("Language", "Units of measurement", "Speech dialog system", "Audi smartphone interface (grey)", "Display brightness", "Factory settings", "System update", "Data encryption", "Version information"), names(m)); eq(8, w.select(8).selected()); eq(2, w.select(2).selected()); eq(0, w.select(0).selected());
        w.key(Keys.Key.KNOB); Page lang = w.settle(); eq(List.of("English", "Español", "Français"), names(lang)); w.key(Keys.Key.BACK); w.settle(); w.select(5); w.key(Keys.Key.KNOB); Page fs = w.settle(); eq(110021, fs.id()); ok(!fs.entries().get(fs.entries().size() - 1).enabled()); w.select(1); w.key(Keys.Key.KNOB); w.settle(); eq("Restore factory settings", w.select(fs.entries().size() - 1).entries().get(fs.entries().size() - 1).text()); w.key(Keys.Key.KNOB); Page yes = w.settle(); eq(List.of("Yes", "No"), names(yes)); eq(1, w.select(1).selected()); eq(0, w.select(0).selected()); s.close();
    }
    // ---- the walk itself, on a pretend MMI
    private static FakeMmi.Scr scr(int id, String title, Page.Kind k, Integer back) { return new FakeMmi.Scr(id, title, k, back); }
    /** MENU 1; RADIO 10 with a list, a ring, a dial, two bands that share the names of their soft keys, a dead end, an unknown and an empty page */
    private static FakeMmi pretend() {
        FakeMmi m = new FakeMmi(); Page.Kind L = Page.Kind.LIST, R = Page.Kind.RING, D = Page.Kind.DIAL, N = Page.Kind.NOTE; m.apps.put(Keys.Key.MENU, 1); m.apps.put(Keys.Key.RADIO, 10); m.at = 1;
        FakeMmi.Scr lng = scr(15, "FM", L, 11); for (int i = 1; i <= 20; i++) lng.row("Row " + i, "tick");
        return m.add(scr(1, "Menu", R, null).row("Radio", 10), scr(10, "FM", L, 1).row("Settings", 11).row("Band AM", 20).row("Tick", "tick").row("Nothing", null).key(Keys.Key.SK_SW, "Controls", 12),
            scr(11, "FM", L, 10).row("Dial", 13).row("Long", 15).row("Odd", 16).row("Empty", 17).row("Stuck", "stuck").row("Dead end", 14), scr(12, "FM", R, 10).row("Scan", null).row("Freeze name", "tick"), scr(13, "FM", D, 11), scr(14, "FM", L, null).row("Only", null), lng, scr(16, "FM", N, 11).odd("TimeZoneWidgetD4"), scr(17, "FM", N, 11),
            scr(20, "AM", L, 10).row("540", null).key(Keys.Key.SK_SW, "Controls", 22).key(Keys.Key.SK_SE, "Options", 23).key(Keys.Key.SK_NW, "Presets", 24), scr(23, "AM", L, 20).row("Sort", "tick"), scr(24, "AM", D, 20), scr(22, "AM", R, 20).row("Scan AM", null));
    }
    private static Path rules() throws Exception { Path p = temp().resolve("rules.txt"); write(p, "! | known fault | 3D: known\n1 | = | area MENU\n"); return p; }
    /** the walk as WalkMain does it: rounds with a fresh MMI until nothing is left */
    private static List<String> rounds(java.util.function.Supplier<FakeMmi> mmi, int seconds, int[] count) throws Exception {
        List<String> lines = new ArrayList<>(), left = List.of(); for (count[0] = 1; count[0] < 200; count[0]++) { Walk.Round r = Walk.round(mmi.get(), rules(), "RADIO", seconds, left, lines); lines = r.lines(); left = r.left(); if (left.isEmpty()) { lines.add(0, r.head()); return lines; } } throw new AssertionError("no end");
    }
    private static String line(List<String> l, String entry) { List<String> f = l.stream().filter(x -> x.startsWith("RADIO") && x.contains(entry + " : ")).toList(); eq(1, f.size()); return f.get(0); }
    static void walker() throws Throwable {
        int[] n = {0}; List<String> whole = rounds(EmuTests::pretend, 100000, n); whole.forEach(System.out::println); eq(1, n[0]); eq("FINISHED", whole.get(0));
        // everything is reached, also what has the same soft key on another band, and the last row of a long list
        for (String x : List.of("Controls > Freeze name : CHANGES", "Band AM > Controls > Scan AM : SAME", "Long > Row 10 : CHANGES", "Long > rows 11 to 19 : SKIPPED", "Long > Row 20 : CHANGES", "Dial > (dial) : CHANGES", "Dead end > (back) : NO_WAY_BACK", "Odd > (knob) : CHANGES 16 scr16  [not understood: TimeZoneWidgetD4]", "Empty > (nothing to choose) : EMPTY", "Settings > Stuck : CHANGES 11 scr11  [stays changed]", "RADIO > Nothing : SAME", "RADIO > Tick : CHANGES 10 scr10")) if (whole.stream().noneMatch(l -> l.contains(x))) throw new AssertionError("missing: " + x);
        // a value is back as it was: pressed twice, not once
        FakeMmi one = pretend(); Walk.round(one, rules(), "RADIO", 100000, List.of(), List.of()); eq(2L, one.seen.stream().filter(x -> x.equals("10/Tick")).count()); ok(one.ticked.stream().noneMatch(x -> x.matches("\\d+/\\d+")));
        // stopped at any moment and gone on with: the same lines as in one go, none twice
        java.util.function.Function<List<String>, List<String>> bare = l -> l.stream().map(x -> x.replaceAll("  \\[.*", "")).sorted().toList();
        for (int s = 16; s < 140; s++) { List<String> cut = rounds(EmuTests::pretend, s, n); eq("FINISHED", cut.get(0)); if (!bare.apply(whole).equals(bare.apply(cut))) { List<String> a = new ArrayList<>(bare.apply(whole)), b = new ArrayList<>(bare.apply(cut)); a.removeAll(b); b.removeAll(bare.apply(whole)); throw new AssertionError("stopped every " + s + " s: missing " + a + ", too many " + b + ", " + bare.apply(whole).size() + " and " + bare.apply(cut).size() + " lines"); } if (s < 60) ok(n[0] > 1); }
    }
    /** an app key that opens the place where one was last, as Audi's radio does with the band: the walk goes on from there and does not start again for every entry */
    static void walksticky() throws Throwable {
        int[] n = {0}; List<String> whole = rounds(EmuTests::pretend, 100000, n), l = rounds(() -> { FakeMmi m = new FakeMmi() { @Override public void key(Keys.Key k) { if (k == Keys.Key.BACK && at != 10 && at == apps.get(Keys.Key.RADIO)) { super.key(Keys.Key.MENU); return; } super.key(k); if (at == 20 || at == 11) apps.put(Keys.Key.RADIO, at); } }; FakeMmi p = pretend(); m.all.putAll(p.all); m.apps.putAll(p.apps); m.at = 1; return m; }, 100000, n);
        java.util.function.Function<List<String>, List<String>> bare = x -> x.stream().filter(y -> !y.contains("(back)")).map(y -> y.replaceAll("  \\[.*", "")).sorted().toList(); eq(bare.apply(whole), bare.apply(l)); System.out.println(n[0] + " rounds"); ok(n[0] <= 3);
        // a page that opens only after something else was changed is gone after a fresh start: the walk comes to an end and says so; only the Back key may stay untried
        java.util.function.Supplier<FakeMmi> locked = () -> { FakeMmi m = new FakeMmi() { @Override public void key(Keys.Key k) { if (k == Keys.Key.KNOB && at == 11 && sel == 5 && ticked.stream().noneMatch(x -> x.startsWith("11/4/"))) { keys++; return; } super.key(k); } }; FakeMmi p = pretend(); m.all.putAll(p.all); m.apps.putAll(p.apps); m.at = 1; return m; }; int gone = 0;
        eq("FINISHED", rounds(locked, 100000, n).get(0)); for (int s = 16; s < 140; s++) { l = rounds(locked, s, n); ok(n[0] < 60); boolean rest = l.stream().anyMatch(x -> x.contains("(rest)")); eq(!rest, l.get(0).equals("FINISHED")); if (l.stream().anyMatch(x -> x.contains("Dead end > (back) : SKIPPED"))) gone++; } ok(gone > 0);
    }
    static void walkfaults() throws Throwable {
        // a fault at any moment ends up on a line
        Object[][] when = {{10, "enter", "(start)"}, {10, "turn 1", "Band AM"}, {10, "press 3", "Nothing"}, {10, "again 2", "Tick"}, {13, "turn", "(dial)"}, {12, "enter", "Controls"}, {13, "back", "(back)"}, {15, "enter", "Long"}, {16, "turn", "(knob)"}, {17, "back", "(back)"}, {22, "enter", "Controls"}};
        for (Object[] w : when) { int[] n = {0}; List<String> l = rounds(() -> { FakeMmi m = pretend(); m.all.get((Integer) w[0]).fault((String) w[1], "planted"); return m; }, 100000, n); List<String> f = l.stream().filter(x -> x.contains(" : FAULT ")).toList(); if (f.isEmpty() || f.stream().noneMatch(x -> x.contains("> " + w[2] + " : FAULT") && x.contains("planted"))) throw new AssertionError(w[0] + " " + w[1] + " is lost: " + f); }
        // the same fault twice counts twice; a known one is no fault but leaves its reason
        int[] n = {0}; List<String> l = rounds(() -> { FakeMmi m = pretend(); m.all.get(13).fault("enter", "same"); m.all.get(15).fault("enter", "same"); m.all.get(12).fault("enter", "a known fault"); return m; }, 100000, n); ok(line(l, "Settings > Dial").contains("FAULT")); ok(line(l, "Settings > Long").contains("FAULT")); eq("RADIO > Controls : OPENS 12 scr12  [3D: known]", l.stream().filter(x -> x.startsWith("RADIO > Controls : ")).findFirst().get());
        // an MMI that freezes is never "finished", and the rest is still walked
        l = rounds(() -> { FakeMmi m = pretend(); m.all.get(11).to.set(2, "freeze"); return m; }, 100000, n); ok(l.get(0).startsWith("NOT FINISHED")); ok(l.get(0).contains("froze")); ok(line(l, "Settings > Odd").contains("FROZEN")); ok(l.stream().anyMatch(x -> x.contains("Settings > Stuck : "))); ok(l.stream().anyMatch(x -> x.contains("Scan AM : ")));
        // a menu that opens only once per start is walked after a fresh one; one that never opens again is not hidden
        l = rounds(() -> { FakeMmi m = new FakeMmi() { @Override public void key(Keys.Key k) { int was = at; super.key(k); if (was == 11 && at == 13) apps.put(Keys.Key.RADIO, 14); } }; FakeMmi p = pretend(); m.all.putAll(p.all); m.apps.putAll(p.apps); m.at = 1; return m; }, 100000, n); eq("FINISHED", l.get(0)); ok(n[0] > 1); for (String x : List.of("Settings > Stuck", "RADIO > Tick", "Settings > Dial > (dial)")) line(l, x);
        int[] start = {0}; l = rounds(() -> { FakeMmi m = pretend(); if (start[0]++ > 0) m.apps.put(Keys.Key.RADIO, 14); return m; }, 30, n); ok(l.get(0).startsWith("NOT FINISHED")); ok(l.get(0).contains("cannot be reached"));
    }

    /** the whole walk of the sound menu, with the same fault planted on two screens: each time counts */
    static void walk() throws Throwable {
        int[] at = {0}; Starter s = running("test-walk"); Thread plant = new Thread(() -> { while (true) { int n = s.screenId(); if (n != at[0]) { at[0] = n; if (n == 100002 || n == 100003) Guard.fault("planted for the test"); } try { Thread.sleep(10); } catch (InterruptedException e) { return; } } }); plant.setDaemon(true); plant.start();
        Walk w = new Walk(new Walk.Live(s), Path.of("walk/leave-out.txt")); List<Walk.Step> got = w.area("TONE", 95); for (Walk.Step x : got) System.out.println("step " + x);
        Map<String, Walk.Step> by = new LinkedHashMap<>(); for (Walk.Step x : got) if (x.path().equals("TONE")) by.put(x.entry(), x); eq(List.of("Systems", "Bass", "Treble", "Balance/ Fader", "AudioPilot", "Surround"), new ArrayList<>(by.keySet()));
        eq(Walk.Result.FAULT, by.get("Treble").result()); eq(Walk.Result.FAULT, by.get("Bass").result()); eq(1L, s.errors().stream().filter(x -> x.contains("planted")).count()); ok(by.get("Treble").note().contains("planted for the test")); eq(2L, got.stream().filter(x -> x.result() == Walk.Result.FAULT).count()); for (String n : List.of("Systems", "Balance/ Fader", "AudioPilot", "Surround")) eq(Walk.Result.OPENS, by.get(n).result()); eq(100006, by.get("Surround").screen());
        ok(got.stream().anyMatch(x -> x.path().equals("TONE > Systems") && x.entry().equals("Telephone"))); ok(got.stream().anyMatch(x -> x.path().equals("TONE > Bass") && x.entry().equals("(dial)") && x.result() == Walk.Result.CHANGES)); ok(w.finished()); eq(List.of(), w.left());
        // what is left over is written down so that a fresh start can go on with it
        Walk.Left l = new Walk.Left(new Walk.Way(List.of(Keys.Key.SK_NE, 3), "RADIO > Band > AM"), 2); eq(l, Walk.Left.read(l.toString())); s.close();
    }
    static void walk2() throws Throwable {
        Starter s = running("test-walk2");
        // setting the time takes a press for the hours and one for the minutes: the walk leaves it as it was and goes on with the next line
        Walk t = new Walk(new Walk.Live(s), Path.of("walk/leave-out.txt")); List<Walk.Step> time = t.area("MENU+SK_NW", 60); for (Walk.Step x : time) System.out.println("step " + x); eq(List.of("Time", "Date", "Time source", "Time zone", "Time format", "Date format"), time.stream().filter(x -> x.path().equals("MENU+SK_NW") && !x.name().isEmpty() && x.result() != Walk.Result.SKIPPED).map(Walk.Step::entry).filter(e -> e.startsWith("Time") || e.startsWith("Date")).toList());
        s.close();
    }
    static void walk3() throws Throwable {
        Starter s = running("test-walk3");
        // a soft key that could not be tried any more is tried after a fresh start; what is known from before is not walked again
        Walk m = new Walk(new Walk.Live(s), Path.of("walk/leave-out.txt")); m.know("20211\t\tMedia|SK_NE|Source\tStandard settings|SK_NE|Source"); List<Walk.Step> sk = m.goOn("MEDIA", 40, List.of(Walk.Left.read(new Walk.Left(new Walk.Way(List.of(Keys.Key.SK_SE), "MEDIA > Settings"), -1).toString()))); for (Walk.Step x : sk) System.out.println("step " + x); eq("MEDIA > Settings : OPENS 20005 mediaSetupUniversal", sk.get(0).toString()); ok(m.finished());
        // a fault that the emulator is known to cause has its reason in the list and is no FAULT; any other text is one
        Path lo = Path.of(UnitPaths.map("/tmp/known.txt")); Files.writeString(lo, "! | handle, in fi.hybrid | 3D: the page turn\n"); Walk kn = new Walk(new Walk.Live(s), lo); eq(List.of("NullPointerException, in x"), kn.unknown(List.of("RuntimeException: HGJ: invalid handle, in fi.hybrid.x", "NullPointerException, in x"))); eq("3D: the page turn", kn.reasons(List.of("RuntimeException: HGJ: invalid handle, in fi.hybrid.x", "NullPointerException, in x")));
        // Audi's software gives up on a job that gets no answer from the car, and says so in its log only
        eq(List.of(), s.jobsWithoutAnswer().stream().filter(x -> x.contains("planted")).toList()); System.out.println("12:00:00.000 ERROR <App.X.Commandlist> CommandListInterceptor#execute() - Command 'de.audi.tghu.planted.FooCommand' did not respond in time "); ok(s.jobsWithoutAnswer().contains("planted.FooCommand")); s.close();
    }
    static int modelValue(Starter s, int id) throws Throwable { Object m = s.call(s.hmi(), "de.audi.atip.hmi.HMIService", "getModel", id); return (Integer) m.getClass().getMethod("getValue").invoke(m); }
    /** every entry of the sound menu opens with a press and returns with Back, and values are kept */
    static final Object[][] RING = {{"AudioPilot", 100039}, {"Balance/Fader", 100004}, {"Treble", 100002}, {"Bass", 100003}, {"Systems", 100029}, {"Surround", 100006}};
    static void sound() throws Throwable { menu("test-sound", 0); }
    static void sound2() throws Throwable { menu("test-sound2", 3); }
    static void menu(String unit, int first) throws Throwable {
        Starter s = running(unit); Keys k = s.keys(); k.tap(Keys.Key.TONE); until(s, 100038); List<String> bad = new ArrayList<>();
        for (int i = first; i < first + 3; i++) {
            Thread.sleep(300); if (i > 0) k.turn(i == first ? first : 1); Thread.sleep(300); String name = (String) RING[i][0]; int want = (Integer) RING[i][1]; k.tap(Keys.Key.KNOB); for (int n = 0; n < 60 && s.screenId() == 100038; n++) Thread.sleep(50); int to = s.screenId(); System.out.println(name + " opens " + (to == 100038 ? "nothing" : to + " " + s.screenName())); if (to != want) bad.add(name + (to == 100038 ? " opens nothing" : " opens " + to + " instead of " + want)); if (to == 100038) continue;
            Thread.sleep(500);      // Audi discards keys while the screen changes
            int model = to == 100003 ? 100004 : to == 100002 ? 100014 : 0; if (model != 0) { eq(0, modelValue(s, model)); for (int[] step : new int[][]{{2, 2}, {-30, 0}, {-30, -9}, {30, 0}, {4, 4}}) { Thread.sleep(900); k.turn(step[0]); for (int n = 0; n < 40 && modelValue(s, model) != step[1]; n++) Thread.sleep(50); eq(step[1], modelValue(s, model)); } }      // Audi's knob stops at the middle on the way and holds there for a moment
            k.tap(Keys.Key.BACK); until(s, 100038); Thread.sleep(300);
            k.tap(Keys.Key.KNOB); for (int n = 0; n < 60 && s.screenId() == 100038; n++) Thread.sleep(50); if (s.screenId() != to) bad.add(name + " is not selected any more after Back"); if (model != 0) eq(4, modelValue(s, model)); Thread.sleep(300); k.tap(Keys.Key.BACK); until(s, 100038);
            if (!s.errors().isEmpty()) bad.add(name + ": " + s.errors());
        }
        eq(List.of(), bad); s.close();
    }

    static void keys() throws Throwable {
        // what the panel reports: 20 fast taps are 20 presses and 20 releases, in order
        ClassLoader l = audi(); Path f = temp().resolve("empty.car"); write(f, ""); String kp = "org.dsi.ifc.keypanel.DSIKeyPanel";
        try (CarSim c = CarSim.load(f, l)) { List<String> h = new ArrayList<>(); call(c.service(l.loadClass(kp), 0), kp, l, "setNotification", new int[]{23, 25}, listener(l, kp + "Listener", h)); Keys k = new Keys(c); for (int i = 0; i < 20; i++) k.tap(Keys.Key.BACK); k.turn(-2); List<String> got = wait(h, 41); eq(41, got.size()); for (int i = 0; i < 40; i++) eq("updateKey2(1,13," + (i % 2 == 0 ? 1 : 0) + ",0,1)", got.get(i)); eq("updateEncoder2(1,16,-2,0,1)", got.get(40)); }
        // the real HMI
        Starter s = Starter.start(new Starter.Options(FW, "test-keys", Path.of("car/a6-2016.car"), 30)); int taps = 0; for (; taps < 700 && s.state() != Starter.State.RUNNING; taps++) { s.keys().tap(taps % 3 == 0 ? Keys.Key.KNOB : taps % 3 == 1 ? Keys.Key.BACK : Keys.Key.SK_NE); if (taps % 5 == 0) s.keys().turn(1); Thread.sleep(50); } eq(Starter.State.RUNNING, s.state()); ok(taps > 20); eq(List.of(), s.errors()); Thread.sleep(500); s.keys().tap(Keys.Key.RADIO); until(s, 10024); Thread.sleep(500);
        s.keys().tap(Keys.Key.MENU); until(s, 1); selects(s, "Radio"); Thread.sleep(500); s.keys().turn(1); selects(s, "Tone"); s.keys().turn(-1); selects(s, "Radio"); s.keys().tap(Keys.Key.RADIO); until(s, 10024); eq(List.of(), s.errors());
        // software that hangs while it takes in a key
        boolean[] go = {false}; Object hang = java.lang.reflect.Proxy.newProxyInstance(s.loader(), new Class<?>[]{s.loader().loadClass(kp + "Listener")}, (x, m, a) -> { if (m.getDeclaringClass() == Object.class) return m.getName().equals("equals") ? (Object) (x == a[0]) : (Object) 1; synchronized (go) { while (!go[0]) go.wait(); } return null; });
        call(CarSim.current.service(s.loader().loadClass(kp), 0), kp, s.loader(), "setNotification", 25, hang); ok(!s.frozen()); s.keys().tap(Keys.Key.MENU); long t0 = System.currentTimeMillis(); while (!s.frozen() && System.currentTimeMillis() - t0 < 9000) Thread.sleep(50); ok(s.frozen()); ok(System.currentTimeMillis() - t0 > 4000); synchronized (go) { go[0] = true; go.notifyAll(); } for (int n = 0; n < 40 && s.frozen(); n++) Thread.sleep(50); ok(!s.frozen()); s.close();
    }

    /** the car answers enough for a first picture, but the start-up stands still behind it */
    static void half() throws Throwable {
        Path car = temp().resolve("half.car"); write(car, String.join("\n", Files.readAllLines(Path.of("car/a6-2016.car")).stream().filter(x -> !x.contains("DSINavigation.") && !x.contains("DSIMapViewer")).toList())); Starter s = Starter.start(new Starter.Options(FW, "test-half", car, 6));
        for (int i = 0; i < 300 && !(s.state() == Starter.State.WAITING && s.screenId() > 0 && s.waitingFor().contains("NavAvailable")); i++) { Thread.sleep(100); ok(s.state() != Starter.State.RUNNING); } ok(s.screenId() > 0); eq(Starter.State.WAITING, s.state()); ok(s.waitingFor().contains("NavAvailable")); ok(Console.status(s).contains("waiting")); ok(Console.status(s).contains("NavAvailable")); ok(!Console.status(s).startsWith("Running")); s.close();
    }

    /** a car that answers nothing: the emulator must say what it waits for, and must notice Audi's own error reports */
    static void stuck() throws Throwable {
        Path car = temp().resolve("silent.car"); write(car, "# says nothing\n"); Starter s = Starter.start(new Starter.Options(FW, "test-stuck", car, 6));
        for (int i = 0; i < 120 && s.state() != Starter.State.WAITING; i++) Thread.sleep(100);
        eq(Starter.State.WAITING, s.state()); String w = s.waitingFor(); System.out.println(w); ok(w.contains("DSIPowerManagement")); ok(w.contains("StartupManager")); eq(List.of(), s.errors());
        try (var z = new java.util.zip.ZipOutputStream(Files.newOutputStream(Path.of(UnitPaths.map("/tmp/error_1000000-009.zip"))))) { z.putNextEntry(new java.util.zip.ZipEntry("Logs.txt")); z.write("10:47:41.816 ERROR <Fw.Error> Error handler: reason: Made-up reason\njava.lang.IllegalStateException: made up\n\tat x\n".getBytes()); }
        for (int i = 0; i < 30 && s.errors().isEmpty(); i++) Thread.sleep(100); eq(1, s.errors().size()); ok(s.errors().get(0).contains("Made-up reason"));
        System.out.println("java.lang.IllegalStateException: printed\n\tat java.base/java.lang.Thread.run(Thread.java:1)\n\tat de.audi.some.Page.back(Unknown Source)\n\tat de.audi.Other.x(Unknown Source)\nnext line"); eq(1L, s.exceptions().stream().filter(x -> x.equals("IllegalStateException: printed, in de.audi.some.Page.back")).count());
        System.out.println("Exception in thread \"x\" java.lang.ArithmeticException: one\n\tat de.a.One.m(Unknown Source)"); System.out.println("12:00:01 ERROR <App.X> it broke: java.io.IOException: two\n\tat de.a.Two.m(Unknown Source)"); System.out.println("de.a.Broken: three\n\tat de.a.Three.m(Unknown Source)"); System.out.println("java.lang.NoSuchMethodError: four"); System.out.println("java.lang.NullPointerException: five\n\tat java.util.Vector.x(Unknown Source)\nplain text");
        List<String> ex = s.exceptions(); for (String z : new String[]{"ArithmeticException: one, in de.a.One.m", "IOException: two, in de.a.Two.m", "Broken: three, in de.a.Three.m", "NoSuchMethodError: four", "NullPointerException: five, in java.util.Vector.x"}) if (!ex.contains(z)) throw new AssertionError("missed: " + z + " in " + ex); s.close();
    }

    public static void main(String[] a) throws Exception {
        boolean bad = false;
        for (String g : a) try { EmuTests.class.getDeclaredMethod(g).invoke(null); System.out.println(g + " OK"); }
            catch (java.lang.reflect.InvocationTargetException e) { bad = true; System.out.println(g + " FAILED: " + e.getCause()); for (StackTraceElement x : e.getCause().getStackTrace()) if (x.getClassName().startsWith("emu.")) System.out.println("    " + x); }
        System.exit(bad ? 1 : 0);
    }
}
