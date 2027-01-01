package emu;

import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Starts Audi's HMI the way the car does and watches how far it gets. One start per process. */
public final class Starter implements AutoCloseable {
    public enum State { STARTING, WAITING, RUNNING, FAILED }
    /** patience: seconds after which a start-up that shows nothing counts as waiting */
    public record Options(Path firmware, String unit, Path car, int patience) { }

    private final VirtualUnit unit; private final CarSim car; private final UnitLoader loader; /** when Audi's software starts; preparing the unit copy does not count */ private volatile long began; private final List<String> errors = new CopyOnWriteArrayList<>(); private final Map<String, String> assumed = new LinkedHashMap<>();
    private final String name; private final int patience; private final Set<String> exceptions = Collections.synchronizedSet(new LinkedHashSet<>()), jobs = Collections.synchronizedSet(new TreeSet<>()), reports = new HashSet<>(); private final PrintStream console = System.out;
    private Listener ear; private volatile State state = State.STARTING; private volatile int screen; private volatile String screenName = ""; private final Keys keys; private volatile double seconds;

    /** the firmware that runs */ public String name() { return name; }
    public State state() { return state; }
    public int screenId() { return screen; }
    public double seconds() { return seconds; }
    public List<String> errors() { return List.copyOf(errors); }
    /** every kind of exception Audi's code printed or logged, with the place it came from; many are harmless */
    /** jobs that Audi's software has given up because the car did not answer; it does the others of the same list only after that */
    public List<String> jobsWithoutAnswer() { synchronized (jobs) { return List.copyOf(jobs); } }
    private final List<String> happened = new ArrayList<>();
    /** errors and exceptions one after the other, each one every time it happens: how many so far, and those after the first n */
    int happened() { if (ear != null) ear.settle(); synchronized (happened) { return happened.size(); } }
    List<String> happenedAfter(int n) { int now = happened(); synchronized (happened) { return List.copyOf(happened.subList(n, now)); } }
    public List<String> exceptions() { if (ear != null) ear.settle(); synchronized (exceptions) { return List.copyOf(exceptions); } }
    public List<String> unanswered() { return car.unanswered(); }
    /** values the car sets somewhere the emulator does not run */
    public Map<String, String> assumed() { return assumed; }
    public UnitLoader loader() { return loader; }
    public Keys keys() { return keys; }

    public static Starter start(Options o) throws EmuException { return new Starter(o); }
    private Starter(Options o) throws EmuException {
        patience = o.patience; name = Firmware.name(o.firmware); Fence.raise(); unit = VirtualUnit.open(o.firmware, Path.of("units"), o.unit); unit.reset(); UnitPaths.set(unit.root()); mkdirs("/tmp", "/var", "/ramdisk", "/dev"); System.setProperty("java.io.tmpdir", UnitPaths.map("/tmp"));
        assumed.put("RUN_MODE", "normal"); assumed.put("OEM", "Audi"); assumed.put("REGION", "NAR"); assumed.put("LOGFILES_DIR", "/tmp"); assumed.forEach((k, v) -> Guard.note("assumed", k + "=" + v));
        Map<String, String> env = new HashMap<>(assumed); env.put("VMOPTIONS", "-Dipl.config.dir=/mnt/app/eso/config/production -Dipl.config.myProcName=hmi");      // from runHMI.sh
        LsdScript s = LsdScript.read(Path.of(UnitPaths.map("/mnt/app/eso/hmi/lsd/lsd.sh")), env, UnitShell::run); if (s.codeList().contains("/eso/hmi/lsd/jars/addon.jar")) System.setProperty("emu.addon", "loaded"); List<Path> code = new ArrayList<>();
        for (String c : s.codeList()) { Path p = Path.of(UnitPaths.map(c)); if (!Files.exists(p)) { Guard.note("missing", c); continue; } code.add(c.endsWith(".jxe") ? Converter.jarFor(p, Path.of("out/conv")) : p); }
        s.vmOptions().forEach(v -> Guard.note("not applied", v + " (this PC's Java runs instead of the car's)"));
        s.properties().forEach(System::setProperty); System.setProperty("LOG", System.getProperty("emu.log", "all=2"));      // Audi's own log: errors only, or e.g. all=2,Fw.Domain=6
        PrintStream listen = new PrintStream(ear = new Listener(), true); System.setOut(listen); System.setErr(listen); if (Engine3D.prepare()) { if (System.getProperty("platform") == null) System.setProperty("platform", "QNX"); } else { System.setProperty("PCSIM_NO3D", "true"); Guard.note("3D", "Audi's own switch for a PC without 3D (PCSIM_NO3D) is on"); }
        Path hmi = Converter.jarFor(Path.of(UnitPaths.map("/ifs/lsd.jxe")), Path.of("out/conv")); loader = new UnitLoader(code, StandIns.folderFor(hmi), UnitLoader.carClasses(hmi, unit.root())); car = CarSim.load(o.car, loader); CarSim.current = car; keys = new Keys(car); Guard.onFault = this::error; CarSim.problems = t -> problem("car answer", t); Guard.onExit = () -> { errors.add("the HMI asked to stop"); to(State.FAILED); };
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> problem("thread " + t.getName(), e));
        Thread main = new Thread(() -> { try { loader.loadClass("de.dreisoft.lsd.LSD").getMethod("main", String[].class).invoke(null, (Object) new String[0]); } catch (InvocationTargetException e) { problem("start", e.getCause()); to(State.FAILED); } catch (ReflectiveOperationException | LinkageError e) { problem("start", e); to(State.FAILED); } }, "hmi-main");
        main.setContextClassLoader(loader); began = System.nanoTime(); main.start(); Thread w = new Thread(this::watch, "emu-watch"); w.setDaemon(true); w.start(); Thread p = new Thread(this::pulse, "emu-pulse"); p.setDaemon(true); p.start();
    }
    private void mkdirs(String... d) throws EmuException { try { for (String x : d) Files.createDirectories(Path.of(UnitPaths.map(x))); } catch (IOException e) { throw new EmuException("Cannot prepare the unit copy: " + e, e); } }
    private void problem(String where, Throwable t) { StringWriter w = new StringWriter(); t.printStackTrace(new PrintWriter(w)); System.out.println("[emu] problem in " + where + ": " + w); error(where + ": " + t); }
    private void error(String m) { happened(m); if (errors.size() < 50 && !errors.contains(m)) errors.add(m); }
    private void happened(String m) { synchronized (happened) { if (happened.size() < 100_000) happened.add(m); } }

    /** passes everything on to the emulator's log and picks out exceptions: the line before the first "at ..." is what happened, the first
     *  "at" that is not Java itself is where. An exception's name without any "at" counts too. */
    private final class Listener extends OutputStream {
        private static final java.util.regex.Pattern NAME = java.util.regex.Pattern.compile("(?:[A-Za-z_][\\w$]*\\.)+([A-Z][\\w$]*)(?::\\s*(.*))?$"), THROWN = java.util.regex.Pattern.compile("(?:[a-z_][\\w$]*\\.)+([A-Z][\\w$]*(?:Exception|Error|Throwable))(?::\\s*(.*))?$"), JOB = java.util.regex.Pattern.compile("execute\\(\\) - Command '(?:de\\.audi\\.tghu\\.)?([\\w.$]+)' did not respond in time"), AT = java.util.regex.Pattern.compile("\\s+at (?:[\\w.@]+/)*([\\w.$<>]+)\\(.*");
        private final ByteArrayOutputStream line = new ByteArrayOutputStream(); private String before = "", open, first;
        @Override public synchronized void write(int b) { console.write(b); if (b == '\n') { read(line.toString().stripTrailing()); line.reset(); } else line.write(b); }
        @Override public synchronized void write(byte[] b, int o, int n) { for (int i = o; i < o + n; i++) write(b[i]); }
        @Override public void flush() { console.flush(); }
        private String name(java.util.regex.Pattern p, String l) { java.util.regex.Matcher m = p.matcher(l); return !m.find() ? null : m.group(1) + (m.group(2) == null || m.group(2).isEmpty() ? "" : ": " + m.group(2)); }
        private void finish() { if (open != null) { String x = first == null ? open : open + ", in " + first; exceptions.add(x); happened(x); } open = first = null; }
        private void read(String l) {
            if (l.startsWith("[emu] ")) { finish(); before = ""; return; }
            java.util.regex.Matcher a = AT.matcher(l);
            if (a.matches()) { String m = a.group(1); if (open == null && !before.isEmpty()) { open = name(NAME, before); if (open == null) open = before.length() > 120 ? before.substring(0, 120) : before; } before = ""; if (open == null) return; if (first == null) first = m; if (!m.matches("(java|javax|jdk|sun|emu)\\..*")) { first = m; finish(); } return; }
            java.util.regex.Matcher j = JOB.matcher(l); if (j.find()) jobs.add(j.group(1));
            finish(); String t = name(THROWN, l); if (t != null) open = t; before = l;
        }
        synchronized void settle() { finish(); }
    }
    /** Audi's software writes a report into /tmp when it catches a serious error, in the car and here */
    private void readReports() {
        File[] f = new File(UnitPaths.map("/tmp")).listFiles((d, n) -> n.startsWith("error_") && n.endsWith(".zip")); if (f == null) return;
        for (File z : f) if (!reports.contains(z.getName())) try (var zip = new java.util.zip.ZipFile(z)) { var e = zip.getEntry("Logs.txt"); String t = e == null ? "" : new String(zip.getInputStream(e).readAllBytes()), why = ""; for (String l : t.split("\n")) if (l.contains("Error handler: reason:")) why = l.substring(l.indexOf("reason:") + 7).strip(); reports.add(z.getName()); error("Audi's error report " + z.getName() + ": " + (why.isEmpty() ? "no reason given" : why)); } catch (IOException e) { }      // still being written: next time
    }

    /** a service of the running HMI, or null */
    public Object service(String type) { try { Object bc = loader.loadClass("de.esolutions.fw.dsi.AdapterActivator").getField("bundleContext").get(null); if (bc == null) return null; Class<?> b = loader.loadClass("org.osgi.framework.BundleContext"), r = loader.loadClass("org.osgi.framework.ServiceReference"); Object ref = b.getMethod("getServiceReference", String.class).invoke(bc, type); return ref == null ? null : b.getMethod("getService", r).invoke(bc, ref); } catch (ReflectiveOperationException e) { return null; } }
    public Object call(Object o, String type, String method, Object... a) throws Throwable { for (Method m : loader.loadClass(type).getMethods()) if (m.getName().equals(method) && m.getParameterCount() == a.length) try { return m.invoke(o, a); } catch (InvocationTargetException e) { throw e.getCause(); } throw new NoSuchMethodException(type + "." + method); }

    /** Audi's HMI service, or null while it is not up yet */
    public Object hmi() throws Throwable { Object fw = service("de.audi.atip.base.IFrameworkAccess"); return fw == null ? null : call(fw, "de.audi.atip.base.IFrameworkAccess", "getHMIService"); }
    /** Audi's own name for the screen that is shown */
    public String screenName() { return screenName; }
    private String nameOf(int id) { try { return id == 0 ? "" : String.valueOf(call(null, "de.audi.atip.diag.HMIDiagScreenNameMapping", "getScreenName", id)); } catch (Throwable t) { return ""; } }

    /** FAILED is final */
    private synchronized void to(State s) { if (state != State.FAILED) state = s; }
    /** Audi's start-up manager, once it exists */
    private Object startup() throws Throwable { Object fw = service("de.audi.atip.base.IFrameworkAccess"); return fw == null ? null : call(fw, "de.audi.atip.base.IFrameworkAccess", "getStartupMgr"); }
    private boolean completed() { try { Object m = startup(); return m != null && (Boolean) call(m, "de.audi.atip.base.StartupManager", "isStartupCompleted"); } catch (Throwable t) { return false; } }

    private void watch() {
        while (state != State.FAILED) {
            try { Object hmi = hmi(); int id = hmi == null ? 0 : (Integer) call(hmi, "de.audi.atip.hmi.HMIService", "getCurrentScreenID"); id = Math.max(0, id); if (id != screen) screenName = nameOf(id); screen = id; } catch (Throwable t) { screen = 0; screenName = ""; }
            // it runs when it shows a screen AND Audi's own start-up says it is complete; one without the other is waiting
            readReports(); double now = (System.nanoTime() - began) / 1e9; if (state != State.RUNNING) { if (screen > 0 && hgpc.Hwg.screen != null && completed()) { seconds = now; to(State.RUNNING); } else if (now > patience) to(State.WAITING); }
            try { Thread.sleep(100); } catch (InterruptedException e) { return; }
        }
    }
    /** Audi's thread that handles keys and draws the screens waits for work many times a second; when it has not done so for this long, it hangs */
    private static final long HANGS = 5_000_000_000L;
    private volatile long idle = System.nanoTime();
    /** true when Audi's software has stopped reacting to keys: it hangs while taking one in, or while handling one */
    public boolean frozen() { return state == State.RUNNING && (System.nanoTime() - idle > HANGS || car.busyFor("DSIKeyPanel", 0) > HANGS); }
    private volatile Thread events;
    /** true while Audi's event thread is doing something, for example building a screen */
    boolean working() { Thread t = events; if (t == null) return false; for (StackTraceElement e : t.getStackTrace()) if (e.getMethodName().equals("waitForNextJob")) return false; return true; }
    private void pulse() {
        while (state != State.FAILED) {
            if (events == null || !events.isAlive() || !events.getName().endsWith("Dispatcher-HMIEvent")) { Thread f = null; for (Thread t : Thread.getAllStackTraces().keySet()) if (t.getName().endsWith("Dispatcher-HMIEvent")) f = t; events = f; }
            if (state != State.RUNNING) idle = System.nanoTime(); else if (events != null && !working()) idle = System.nanoTime();
            try { Thread.sleep(50); } catch (InterruptedException e) { return; }
        }
    }
    /** what the start-up stands still for, in Audi's own words, and which car services have not answered */
    public String waitingFor() {
        Set<String> r = new LinkedHashSet<>(), quiet = new LinkedHashSet<>();
        Thread.getAllStackTraces().forEach((t, st) -> { if (t.getName().contains("Startup")) for (int i = 0; i < st.length; i++) if (st[i].getClassName().startsWith("de.audi.") && st[i].getMethodName().startsWith("waitFor")) { r.add(st[i].getClassName().endsWith("StartupSyncer") ? triggers() + " (StartupManager)" : st[i].getMethodName().substring(7) + " (" + st[i].getClassName().replaceFirst(".*\\.", "") + ")"); break; } });
        for (String u : car.unanswered()) quiet.add(u.substring(0, u.indexOf('.'))); return (r.isEmpty() ? "nothing in particular" : String.join(", ", r)) + (quiet.isEmpty() ? "" : "; no answer yet from " + String.join(", ", quiet.stream().limit(6).toList()) + (quiet.size() > 6 ? " and " + (quiet.size() - 6) + " more" : ""));
    }
    /** the names of the start-up manager's triggers that somebody waits for and that have not come */
    private String triggers() {
        List<String> r = new ArrayList<>(); try { Object m = startup(); if (m != null) for (java.lang.reflect.Field f : m.getClass().getDeclaredFields()) if (f.getType().getSimpleName().equals("StartupSyncer")) { f.setAccessible(true); Object y = f.get(m); if (y == null) continue; String name = f.getName(); boolean came = false; for (java.lang.reflect.Field g : y.getClass().getDeclaredFields()) { g.setAccessible(true); if (g.getType() == String.class && g.get(y) != null) name = (String) g.get(y); if (g.getType() == boolean.class && g.getName().toLowerCase(Locale.ROOT).contains("trigger")) came |= g.getBoolean(y); } if (!came) r.add(name); } } catch (Throwable t) { } return r.isEmpty() ? "a trigger" : String.join(" or ", r);
    }
    @Override public void close() { System.setOut(console); car.close(); unit.close(); }
}
