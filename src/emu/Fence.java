package emu;

import java.nio.file.Path;
import java.security.Permission;
import java.util.Set;

/** The last line between the car's software and this PC. The loader already redirects the usual calls; whatever takes another way (reflection,
 *  other class loaders, new file functions) ends here. Who is asking is decided by the nearest code on the stack that is not Java itself. */
@SuppressWarnings("removal")
final class Fence extends SecurityManager {
    private enum Who { CAR, EMULATOR, JAVA }
    private static final Path HOME = Path.of("").toAbsolutePath().normalize(), JAVA = Path.of(System.getProperty("java.home")).toAbsolutePath().normalize();
    private static final Set<Path> READABLE = Set.of(JAVA, HOME.resolve("out"), HOME.resolve("bin")); private static final Set<String> MAY_START = Set.of("emu.Converter", "emu.EmuWindow");
    private static final ClassLoader OURS = Fence.class.getClassLoader(), PLATFORM = ClassLoader.getPlatformClassLoader();
    /** the fence's own work (loading a class, writing the log) must not ask the fence again */
    private static final ThreadLocal<Boolean> BUSY = ThreadLocal.withInitial(() -> false); private interface Check { void run(); }
    private static void check(Check c) { if (BUSY.get()) return; BUSY.set(true); try { c.run(); } finally { BUSY.set(false); } }
    private Fence() { }

    /** Put the fence up; without it nothing of the car's software may start. */
    static synchronized void raise() throws EmuException {
        if (System.getSecurityManager() instanceof Fence) return;
        Who.values(); check(() -> { }); Guard.counts(); path("x");
        try { System.setSecurityManager(new Fence()); } catch (UnsupportedOperationException e) { throw new EmuException("The emulator needs Java 21, 22 or 23 and must be started with its start file. Other versions cannot keep the car's software away from this PC."); }
    }
    private Class<?> nearest() { for (Class<?> c : getClassContext()) { if (c.getName().startsWith("emu.Fence")) continue; ClassLoader l = c.getClassLoader(); if (l != null && l != PLATFORM) return c; } return null; }
    private Who who() { Class<?> c = nearest(); return c == null ? Who.JAVA : c.getClassLoader() == OURS ? Who.EMULATOR : Who.CAR; }
    private static void refuse(String kind, String what) { Guard.note(kind, what); throw new SecurityException("The emulator does not allow this (" + kind + "): " + what); }
    private static Path path(String f) { return Path.of(f).toAbsolutePath().normalize(); }

    private void change(String f) {
        Who w = who(); if (w == Who.EMULATOR) return; Path p = path(f), unit = UnitPaths.root();
        if (unit != null && p.startsWith(unit)) { Guard.note("file written", UnitPaths.unmap(p.toString())); return; } if (kept(p)) { Guard.note("file written", "/mnt/persist/" + p.getFileName()); return; } if (w == Who.JAVA && p.startsWith(HOME)) return; refuse("outside", "write " + p);
    }
    @Override public void checkWrite(String f) { check(() -> change(f)); }
    @Override public void checkDelete(String f) { check(() -> change(f)); }
    @Override public void checkRead(String f) { check(() -> look(f)); }
    /** the folder that stands for /mnt/persist, when there is one */
    private static boolean kept(Path p) { String f = System.getProperty("emu.flash"); return f != null && p.startsWith(Path.of(f).toAbsolutePath().normalize()); }
    private void look(String f) { if (who() != Who.CAR) return; Path p = path(f), unit = UnitPaths.root(); if (unit != null && p.startsWith(unit) || kept(p)) return; for (Path r : READABLE) if (p.startsWith(r)) return; refuse("outside", "read " + p); }
    @Override public void checkRead(String f, Object c) { checkRead(f); }
    @Override public void checkExec(String c) { check(() -> { Class<?> n = nearest(); boolean guard = n != null && n.getName().equals("emu.UnitShell") && path(c).equals(UnitShell.SHELL); if (who() != Who.EMULATOR || !guard && !MAY_START.contains(n.getName())) refuse("program", c); }); }
    @Override public void checkConnect(String h, int port) { if (port < 0 && h != null && h.matches("localhost|127\\.[0-9.]+|::1|\\[::1\\]|0:0:0:0:0:0:0:1")) return; check(() -> refuse("network", port < 0 ? "look up " + h : "connect to " + h + ":" + port)); }
    @Override public void checkConnect(String h, int port, Object c) { checkConnect(h, port); }
    @Override public void checkListen(int port) { check(() -> refuse("network", "listen on " + port)); }
    @Override public void checkAccept(String h, int port) { check(() -> refuse("network", "accept from " + h)); }
    @Override public void checkMulticast(java.net.InetAddress a) { check(() -> refuse("network", "multicast")); }
    @Override public void checkExit(int code) { check(() -> { if (who() == Who.CAR) { Guard.exit(code); throw new SecurityException("The emulator does not let the car's software end the program"); } }); }
    @Override public void checkLink(String lib) { check(() -> link(lib)); }
    private void link(String lib) {
        for (Class<?> c : getClassContext()) { String n = c.getName(); if (n.startsWith("emu.Fence") || n.equals("java.lang.System") || n.equals("java.lang.Runtime") || n.startsWith("java.lang.reflect.") || n.startsWith("jdk.internal.reflect.")) continue; if (c.getClassLoader() != null && c.getClassLoader() != OURS && c.getClassLoader() != PLATFORM) refuse("library", lib); return; }
    }
    @Override public void checkPermission(Permission p) { if (p instanceof RuntimePermission && p.getName().equals("setSecurityManager")) check(() -> refuse("fence", "remove the emulator's protection")); }
    @Override public void checkPermission(Permission p, Object c) { checkPermission(p); }
    // everything else is harmless here
    @Override public void checkPropertiesAccess() { }
    @Override public void checkPropertyAccess(String k) { }
    @Override public void checkPrintJobAccess() { }
    @Override public void checkPackageAccess(String p) { }
    @Override public void checkPackageDefinition(String p) { }
    @Override public void checkSetFactory() { }
    @Override public void checkSecurityAccess(String t) { }
    @Override public void checkCreateClassLoader() { }
    @Override public void checkAccess(Thread t) { }
    @Override public void checkAccess(ThreadGroup g) { }
    @Override public void checkRead(java.io.FileDescriptor f) { }
    @Override public void checkWrite(java.io.FileDescriptor f) { }
}
