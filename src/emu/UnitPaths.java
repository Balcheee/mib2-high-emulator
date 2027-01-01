package emu;

import java.io.File;
import java.io.IOException;
import java.nio.file.*;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Unit paths (/eso/hmi/...) to places inside the unit copy and back. Nothing maps outside the copy. Called from rewritten code. */
public final class UnitPaths {
    private static volatile Path root; /** paths already compared; as text, because Windows paths are equal in any case */ private static final Set<String> exact = ConcurrentHashMap.newKeySet();
    /** runHMI.sh changes into this folder before it starts the HMI, so relative paths start here */
    static final String HOME = "/mnt/app/eso";
    public static void set(Path unitRoot) { exact.clear(); root = unitRoot.toAbsolutePath().normalize(); }
    static Path root() { return root; }

    public static String map(String p) {
        if (p == null || p.isEmpty()) return p; Path r = root; String s = p.replace('\\', '/'), base = r.toString().replace('\\', '/');
        if (s.matches("/+[A-Za-z]:/.*")) s = s.replaceFirst("^/+", "");      // the path part of a file: address
        if (s.equalsIgnoreCase(base) || s.regionMatches(true, 0, base + "/", 0, base.length() + 1)) s = s.substring(base.length());
        else if (s.matches("/?[A-Za-z]:.*")) { Guard.note("outside", p); s = "/outside" + s.substring(s.indexOf(':') + 1).replaceFirst("^/*", "/"); }
        else if (!s.startsWith("/")) s = HOME + "/" + s;
        Path rel = Path.of("/").resolve(s.replaceFirst("^/+", "/").replaceAll("[:*?\"<>|]", "_")).normalize(); String n = rel.toString().replace('\\', '/').replaceFirst("^[A-Za-z]:", ""); if (!n.startsWith("/")) n = "/" + n;
        String flash = System.getProperty("emu.flash"); if (flash != null && n.startsWith("/mnt/persist/")) return Path.of(flash, n.substring(13)).toAbsolutePath().toString();      // kept from one start to the next, as for the start guard
        Path t = r.resolve(n.substring(1)); if ((n.equals("/eso") || n.startsWith("/eso/")) && !Files.exists(t)) t = r.resolve("mnt/app" + n);
        return sameCase(t).toString();
    }
    /** The car tells upper and lower case apart, Windows does not: a name in the wrong case must not find the file. */
    private static Path sameCase(Path t) {
        Path at = root; for (Path name : root.relativize(t)) { Path next = at.resolve(name); if (name.toString().isEmpty() || exact.contains(next.toString())) { at = next; continue; } if (!Files.exists(next, LinkOption.NOFOLLOW_LINKS)) return t;
            try { if (!next.toRealPath(LinkOption.NOFOLLOW_LINKS).getFileName().toString().equals(name.toString())) { Guard.note("wrong case", unmap(t.toString())); Path w = at.resolve(name + "~not-in-the-car"); return next.equals(t) ? w : w.resolve(next.relativize(t)); } } catch (IOException e) { return t; } exact.add(next.toString()); at = next; }
        return t;
    }
    /** what the car's software would see as the path of this file */
    public static String unmap(String p) {
        if (p == null) return null; String s = p.replace('\\', '/'), base = root.toString().replace('\\', '/');
        if (s.equalsIgnoreCase(base)) return "/"; return s.regionMatches(true, 0, base + "/", 0, base.length() + 1) ? s.substring(base.length()) : s;
    }
    public static String join(String parent, String child) { return parent == null ? map(child) : map(parent.isEmpty() ? "/" + child : parent + "/" + child); }
    public static String join(File parent, String child) { return parent == null ? map(child) : map(parent.getPath() + "/" + child); }
    public static String uri(java.net.URI u) { return map(new File(u).getPath().replaceFirst("^[\\\\/]+", "/")); }
    public static String parent(File f) { File p = parentFile(f); return p == null ? null : unmap(p.getPath()); }
    public static File parentFile(File f) { return Path.of(f.getPath()).toAbsolutePath().normalize().equals(root) ? null : f.getParentFile(); }
    public static File[] roots() { return new File[]{root.toFile()}; }
}
