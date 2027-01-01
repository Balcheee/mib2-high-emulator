package emu;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** What happens when Audi's code (or an add-on) would touch the PC: refuse or replace it, log it once, count it. Called from rewritten code. */
public final class Guard {
    private static final Map<String, Integer> counts = new ConcurrentHashMap<>(), details = new ConcurrentHashMap<>(); public static volatile Runnable onExit; public static volatile java.util.function.Consumer<String> onFault;
    public static Map<String, Integer> counts() { return new TreeMap<>(counts); }
    /** "kind: what" with how often it happened */
    public static Map<String, Integer> details() { return new TreeMap<>(details); }
    public static void note(String kind, String what) { counts.merge(kind, 1, Integer::sum); if (details.merge(kind + ": " + what, 1, Integer::sum) == 1) System.out.println("[emu] " + kind + ": " + what); }

    /** what the car's Java says about itself; everything else comes from the start script */
    private static final Map<String, String> CAR = Map.of("os.name", "QNX", "os.arch", "arm", "file.separator", "/", "path.separator", ":", "java.io.tmpdir", "/tmp", "user.dir", UnitPaths.HOME);
    public static String property(String n) { String v = CAR.get(n); return v != null ? v : System.getProperty(n); }
    public static String property(String n, String d) { String v = property(n); return v != null ? v : d; }

    /** something that would go wrong in the car, or that the emulator cannot vouch for: shown in the window as a fault, once */
    public static void fault(String what) { note("fault", what); java.util.function.Consumer<String> f = onFault; if (f != null) f.accept(what); }

    public static void network(String what) throws IOException { note("network", what); throw new IOException("The emulator allows no network access: " + what); }
    public static void program(String what) throws IOException { note("program", what); throw new IOException("The emulator starts no programs: " + what); }
    public static void exit(int code) { note("exit", "the HMI asked to stop with code " + code); Runnable r = onExit; if (r != null) r.run(); }
    public static void exit(Runtime r, int code) { exit(code); }
    public static void library(String name) { note("library", name); if (!name.equals("hybrid")) throw new UnsatisfiedLinkError("no " + name + " in the emulator"); }
    public static void nativeCall(String what) { note("native", what); }
    public static InetAddress address(String name) throws IOException { if (name == null || name.isEmpty() || name.equals("localhost") || name.matches("[0-9.]+") || name.contains(":")) return InetAddress.getByName(name); network("look up " + name); return null; }
    /** the car's Java runs without a security manager */
    @SuppressWarnings("removal") public static SecurityManager securityManager() { return null; }
    public static InputStream openStream(URL u) throws IOException { return safe(u).openStream(); }
    public static URLConnection openConnection(URL u) throws IOException { return safe(u).openConnection(); }
    static byte[] bytes(URL u) throws IOException { URLConnection c = u.openConnection(); c.setUseCaches(!u.getProtocol().equals("file")); try (InputStream i = c.getInputStream()) { return i.readAllBytes(); } }
    /** files only, and only from the unit copy or the emulator's own class files */
    private static URL safe(URL u) throws IOException {
        if (u.getProtocol().equals("file")) return file(u); if (!u.getProtocol().equals("jar") || !u.getFile().startsWith("file:")) network(u.toExternalForm()); int i = u.getFile().indexOf("!/"); URL f = new URL(u.getFile().substring(0, i < 0 ? u.getFile().length() : i));
        return new URL("jar:" + file(f) + (i < 0 ? "!/" : u.getFile().substring(i)));
    }
    private static URL file(URL u) throws IOException {
        java.nio.file.Path p; try { p = java.nio.file.Path.of(u.toURI()).toAbsolutePath().normalize(); } catch (URISyntaxException | RuntimeException e) { p = null; }
        java.nio.file.Path own = java.nio.file.Path.of("out").toAbsolutePath().normalize(); if (p != null && (p.startsWith(UnitPaths.root()) || p.startsWith(own))) return u; return new File(UnitPaths.map(URLDecoder.decode(u.getPath(), java.nio.charset.StandardCharsets.UTF_8))).toURI().toURL();
    }
}
