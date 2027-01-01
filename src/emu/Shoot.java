package emu;

import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;

/** Starts the MMI, works its keys and saves pictures:  Shoot UNITFOLDER NAME OUTFOLDER STEP...
 *  STEP: a key (MENU, KNOB, BACK, SK_NE ...), +n or -n (turn the knob), =name (picture), ?name (the widgets of the screen as text), ~ms (wait),

 *  :id/as (makes a page without showing it, gives it the new look as if it had the second number, names our widgets on it), *text (memory of the loaded pictures), &id (one of Audi's pop-ups), _id (shows a page this PC cannot reach by itself, for example a song that plays), >id (one of Audi's events, as if a page had sent it), #id=value (put a value into one of Audi's data fields, to see a page this PC cannot reach), ^number=value (an equipment setting of the MMI), %name (every data field Audi's software keeps, with its value), !name (what the graphics layer was told to draw), Service.value=... (the car reports something, written as in the car file). */
public final class Shoot {
    public static void main(String[] a) { try { run(a); } catch (Throwable t) { System.out.println("@@ stopped: " + t); t.printStackTrace(System.out); System.out.flush(); System.exit(2); } }
    private static void run(String[] a) throws Exception {
        int patience = Integer.getInteger("emu.patience", 40); Starter s = Starter.start(new Starter.Options(Path.of(a[0]), a[1], Path.of(System.getProperty("emu.car", "car/a6-2016.car")), patience)); Path out = Path.of(a[2]); Files.createDirectories(out);
        for (int i = 0; i < patience * 10 && s.state() != Starter.State.RUNNING && s.state() != Starter.State.FAILED; i++) Thread.sleep(100);
        if (s.state() != Starter.State.RUNNING) { System.out.println("@@ not running: " + s.state() + " " + s.waitingFor() + " " + s.errors()); System.out.flush(); System.exit(1); }
        still(s); Thread.sleep(1500); int before = s.happened();      // some of Audi's start-up errors come after the start is complete
       
        for (int i = 3; i < a.length; i++) {
            String x = a[i]; char c = x.charAt(0); String n = x.substring(1);
            if (c == '@') { CarSim.current.now(n); Thread.sleep(300); continue; }      // the car reports something: @Service.value=...
            if (c == 'v' && n.matches("\\d+>\\d+/[\\d.]+")) { String[] q = n.split("[>/]"); double from = Double.parseDouble(q[0]), to = Double.parseDouble(q[1]), sec = Double.parseDouble(q[2]); long t0 = System.nanoTime(); int last = -1; for (double at = 0; at < sec; at = (System.nanoTime() - t0) / 1e9) { int k = (int) Math.round(from + (to - from) * at / sec); if (k != last) CarSim.current.drive(last = k); Thread.sleep(330); } CarSim.current.drive((int) to); Thread.sleep(100); continue; }      // it drives: v0>100/6
            if (c == '=') picture(out.resolve(n + ".png")); else if (c == '~') Thread.sleep(Long.parseLong(n)); else if (c == '?') Files.writeString(out.resolve(n + ".txt"), s.screenId() + " " + s.screenName() + "\n" + tree(s)); else if (c == '!') Files.writeString(out.resolve(n + ".draw.txt"), hgpc.Hwg.dump(4000)); else if (c == '*') System.out.printf("@@ pictures %s: %.1f MB%n", n, hgpc.Hwg.pictures() / 1e6); else if (c == '%') models(s, out.resolve(n + ".models.txt")); else if (c == '#' || c == '^') { set(s, c, n); still(s); } else if (c == '&') { popup(s, Integer.parseInt(n)); still(s); } else if (c == '>') { fire(s, Integer.parseInt(n)); still(s); } else if (c == '_') { show(s, Integer.parseInt(n)); still(s); } else if (c == ':') System.out.println("@@ page " + n + ": " + ours(s, n));
            else if (c == '+' || c == '-') { int k = Integer.parseInt(n); for (int j = 0; j < k; j++) { s.keys().turn(c == '+' ? 1 : -1); Thread.sleep(60); } still(s); }
            else { s.keys().tap(Keys.Key.valueOf(x)); still(s); }
            if (c == '=' || c == '?') { Page q = Page.read(s); System.out.println("@@ " + n + ": " + s.screenId() + " " + s.screenName() + (Boolean.getBoolean("emu.entries") ? "  -> " + (q.selected() < 0 || q.entries().isEmpty() ? "-" : q.entries().get(q.selected()).text()) : "")); }
        }
        List<String> new_ = s.happenedAfter(before); System.out.println("@@ faults while using it: " + new_.size()); new LinkedHashSet<>(new_).stream().limit(12).forEach(f -> System.out.println("@@   " + (f.length() > 220 ? f.substring(0, 220) : f))); System.out.flush(); System.exit(0);
    }
    /** until Audi's event thread has had nothing to do for a while and its screen change is over */
    static void still(Starter s) throws InterruptedException { Thread.sleep(250); int quiet = 0; for (int i = 0; i < 200 && quiet < 12; i++) { quiet = s.working() ? 0 : quiet + 1; Thread.sleep(30); } Thread.sleep(250); }
    static void picture(Path to) throws Exception { BufferedImage c = new BufferedImage(800, 480, BufferedImage.TYPE_INT_RGB); if (Engine3D.picture() != null) c.createGraphics().drawImage(Engine3D.picture(), 0, 0, null); c.createGraphics().drawImage(hgpc.Hwg.screen, 0, 0, null); javax.imageio.ImageIO.write(c, "png", to.toFile()); }
    private static String ours(Starter s, String what) throws Exception { int e = what.indexOf('/'), id = Integer.parseInt(what.substring(0, e)), as = Integer.parseInt(what.substring(e + 1)); Object h; try { h = s.hmi(); } catch (Throwable t) { throw new Exception(t); }
        Object t = open(h, "getTerminalManager", new Class<?>[]{int.class}, 0), r = open(t, "getHMIRegistry", new Class<?>[0]); Object b = open(r, "getHMIBundle", new Class<?>[]{int.class}, id); var f = b.getClass().getDeclaredField("app"); f.setAccessible(true); Object page = open(f.get(b), "getScreen", new Class<?>[]{int.class, int.class}, id, 0);
        var m = s.loader().loadClass("a6.Skin").getDeclaredMethod("dress", s.loader().loadClass("de.audi.atip.hmi.view.Screen"), int.class); m.setAccessible(true); return "" + count(s, m.invoke(null, page, as));
    }
    private static List<String> count(Starter s, Object w) throws Exception { List<String> n = new ArrayList<>(); if (w.getClass().getName().startsWith("a6.")) n.add(w.getClass().getName()); Object l = open(w, "getChildren", new Class<?>[0]); if (l != null) for (Object k : new ArrayList<>((List<?>) l)) n.addAll(count(s, k)); return n; }
    private static Object open(Object o, String name, Class<?>[] types, Object... with) throws Exception { for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) try { var m = c.getDeclaredMethod(name, types); m.setAccessible(true); return m.invoke(o, with); } catch (NoSuchMethodException e) { } throw new NoSuchMethodException(name); }
    private static void fire(Starter s, int event) throws Exception { try { s.call(s.hmi(), "de.audi.atip.hmi.HMIService", "fireSMEvent", 0, event); } catch (Throwable t) { throw new Exception(t); } }
    private static void popup(Starter s, int id) throws Exception {
        try { Object h = s.hmi(), t = s.call(h, "de.audi.atip.hmi.HMIService", "getHMITerminal", 0), m = s.call(t, "de.audi.tghu.hmi.view.HMITerminalImpl", "getPartialPopupManager"); var show = s.loader().loadClass("de.audi.tghu.hmi.view.PartialPopupManager").getMethod("showPopup", int.class);
            post(s, h, () -> show.invoke(m, id)); } catch (Throwable t) { throw new Exception(t); }
    }
    private interface Job { Object run() throws Exception; }
    /** runs something in Audi's event thread */
    private static void post(Starter s, Object h, Job j) throws Throwable {
        Object d = s.call(h, "de.audi.atip.hmi.HMIService", "getEventDispatcher"), e = s.loader().loadClass("de.audi.atip.hmi.event.RunnableEvent").getConstructor(Runnable.class).newInstance((Runnable) () -> { try { j.run(); } catch (Exception x) { x.printStackTrace(System.out); } });
        for (var x : s.loader().loadClass("de.audi.atip.hmi.event.EventDispatcher").getMethods()) if (x.getName().equals("postEvent") && x.getParameterCount() == 1) { x.invoke(d, e); return; }
    }
    private static void show(Starter s, int id) throws Exception {
        try { Object h = s.hmi(); var x = s.loader().loadClass("de.audi.tghu.fwhmi.FwHMI").getMethod("showScreen", int.class, int.class, int.class, boolean.class, boolean.class, int[].class, boolean.class, int[].class); post(s, h, () -> x.invoke(h, 0, 0, id, false, false, null, false, null)); } catch (Throwable t) { throw new Exception(t); }
    }
    private static void set(Starter s, char kind, String x) throws Exception {
        int e = x.indexOf('='), id = Integer.parseInt(x.substring(0, e)); String v = x.substring(e + 1); Object h; try { h = s.hmi(); } catch (Throwable t) { throw new Exception(t); }
        if (kind == '^') { Class<?> k = s.loader().loadClass("de.audi.atip.sysapp.SysConst"); for (var f : k.getDeclaredFields()) if (f.getType() == int[].class && java.lang.reflect.Modifier.isStatic(f.getModifiers())) { f.setAccessible(true); int[] a = (int[]) f.get(null); if (a != null && a.length > id) a[id] = Integer.parseInt(v); } return; }
        Object m = s.loader().loadClass("de.audi.atip.hmi.HMIService").getMethod("getModel", int.class).invoke(h, id); for (var k : m.getClass().getMethods()) if (k.getParameterCount() == 1 && (k.getName().equals("setValue") && k.getParameterTypes()[0] == int.class || k.getName().equals("setText") && k.getParameterTypes()[0] == String.class)) { k.setAccessible(true); k.invoke(m, k.getName().equals("setText") ? v.replace('_', ' ') : (Object) Integer.parseInt(v)); return; } if (m.getClass().getSimpleName().equals("ResourceLocatorModel")) { m.getClass().getMethod("setResourceLocator", int.class, String.class).invoke(m, -1, v); return; } throw new Exception("cannot set " + id + ", a " + m.getClass().getSimpleName());
    }
    /** every model the apps have registered: module x 10000 + number */
    private static void models(Starter s, Path to) throws Exception {
        StringBuilder b = new StringBuilder(); Object h; try { h = s.hmi(); } catch (Throwable t) { throw new Exception(t); } java.lang.reflect.Method m = s.loader().loadClass("de.audi.atip.hmi.HMIService").getMethod("getModel", int.class);
        for (int id = 0; id < 250_000; id++) { if (id % 10000 == 2000) id += 7999; Object x; try { x = m.invoke(h, id); } catch (ReflectiveOperationException e) { continue; } if (x == null) continue; b.append(id).append(' ').append(x.getClass().getSimpleName()).append(" st=").append(get(x, "getStatus"));
            for (String g : new String[]{"getValue", "getText", "getMetric", "getText1", "getText2", "getMin", "getMax", "getRows", "getNumberOfRows", "getRowCount", "getSelected", "getResourceLocator"}) { Object v = get(x, g); if (v != null) b.append(' ').append(g.substring(3)).append('=').append(String.valueOf(v).replace('\n', '|')); }
            try { int c = (Integer) get(x, "getMaxColumns"), n = Math.min(12, (Integer) get(x, "getMaxRows")); var cell = x.getClass().getMethod("getCell", int.class, int.class); for (int r = 0; r < n; r++) { StringBuilder l = new StringBuilder(); for (int k = 0; k < c; k++) { Object o = cell.invoke(x, r, k); l.append(o == null ? "-" : String.valueOf(o).replace('\n', '|')).append(" ; "); } b.append("\n      row ").append(r).append(": ").append(l); } } catch (Throwable t) { }
            b.append('\n'); }
        Files.writeString(to, b.toString());
    }
    private static String tree(Starter s) throws Exception { StringBuilder b = new StringBuilder(); try { Object w = s.call(s.call(s.hmi(), "de.audi.atip.hmi.HMIService", "getRootWindow", 0), "de.audi.atip.hmi.IRootWindow", "getCurrentScreen"); tree(b, w, ""); } catch (Throwable t) { b.append(t); } return b.toString(); }
    private static Object get(Object o, String m) { for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) try { var x = c.getDeclaredMethod(m); x.setAccessible(true); return x.invoke(o); } catch (ReflectiveOperationException | RuntimeException e) { } return null; }
    private static void tree(StringBuilder b, Object w, String in) {
        b.append(in).append(w.getClass().getSimpleName()).append(" \"").append(get(w, "getWidgetName")).append("\" ").append(get(w, "getX")).append(',').append(get(w, "getY")).append(' ').append(get(w, "getWidth")).append('x').append(get(w, "getHeight")).append(" m").append(get(w, "getModelID"));
        if (Boolean.FALSE.equals(get(w, "isVisible"))) b.append(" hidden"); if (w.getClass().getSimpleName().matches("ButtonWidget.*|Wizard.*")) b.append(" state: value=").append(get(w, "getValue")).append(" pressed=").append(get(w, "isPressed")).append(" status=").append(get(w, "getStatus")).append(" toggle=").append(get(w, "isToggleEnabled")).append(" pics=").append(get(w, "getBitmapIndices") instanceof int[] z0 ? Arrays.toString(z0) : "-").append(" vis=").append(get(w, "getCurrentVisState")).append(" info=").append(get(w, "getInternalInfo")); if (w.getClass().getSimpleName().matches("CursorBar.*|Wizard.*")) b.append(" bar: shown=").append(get(w, "isCursorVisible")).append(" on=").append(get(w, "isOnScreen")).append(" solid=").append(get(w, "getOpacity")).append(" at=").append(get(w, "getCursorPosition")).append(" pics=").append(get(w, "getBitmapIndices") instanceof int[] z ? Arrays.toString(z) : "-"); if (get(w, "getText") instanceof String t && !t.isEmpty()) b.append(" '").append(t.length() > 60 ? t.substring(0, 60) : t).append('\''); b.append('\n');
        if (get(w, "getChildren") instanceof List<?> l) for (Object k : new ArrayList<>(l)) tree(b, k, in + "  ");
    }
}
