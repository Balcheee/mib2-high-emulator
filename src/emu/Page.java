package emu;

import java.lang.reflect.*;
import java.util.*;
import emu.Keys.Key;

/** What a person sees on a screen, read from Audi's own screen objects without changing them: its entries, which one is selected, the soft
 *  keys, and on a page without entries the parts that are not understood here ("odd"). */
public record Page(int id, String name, String title, Kind kind, List<Entry> entries, int selected, Map<Key, String> soft, String odd) {
    Page(int id, String name, String title, Kind kind, List<Entry> entries, int selected, Map<Key, String> soft) { this(id, name, title, kind, entries, selected, soft, ""); }
    /** parts of a screen that only show something */
    private static final java.util.regex.Pattern SHOWS = java.util.regex.Pattern.compile("(Label|Text|SoftKey|Popup|Decorator|Border|Screen|Image|Combo|Button|Timer|Container|DisplayController|CursorBar|ScrollBar|Subtitle|Bitmap|Icon|Menu|Submenu|Background|Animation|Progress|Tooltip|Status|Group|Layer|Info|StatusBar|ToolTip|TouchPad|Virtual|Masked|Divider|Separator).*|.*(Label|Text|Popup|Image|Background)\\w*Widget.*");
    /** LIST: rows; RING: symbols around a ring; DIAL: a value to turn; INPUT: letters and digits; NOTE: nothing to choose */
    public enum Kind { LIST, RING, DIAL, INPUT, NOTE }
    public record Entry(String text, boolean enabled) { }

    public static Page read(Starter s) throws Exception {
        for (int i = 0; ; i++) try { return once(s); } catch (Throwable t) { if (i >= 5) throw new Exception("cannot read the screen: " + t, t); Thread.sleep(40); }      // Audi's software was changing it just then
    }
    /** the name of our own start page, which lies in front of Audi's main menu and tells itself what is on it */
    static final String OURS = "a6ui";
    private static Page once(Starter s) throws Throwable {
        Object screen = call(s.call(s.hmi(), "de.audi.atip.hmi.HMIService", "getRootWindow", 0), "getCurrentScreen"); if (screen == null) return new Page(0, "", "", Kind.NOTE, List.of(), -1, Map.of());
        int id = (Integer) call(screen, "getID"); List<Object> all = new ArrayList<>(); visible(screen, all, 0); String title = ""; Map<Key, String> soft = new EnumMap<>(Key.class); Object main = null; Kind kind = Kind.NOTE;
        for (Object w : all) if (w.getClass().getName().equals("a6.Home") && call(w, "getInternalInfo") instanceof String i) { String[] p = i.split("\n", -1); List<Entry> e = new ArrayList<>(); for (int k = 6; k < p.length; k++) e.add(new Entry(p[k], true)); for (int k = 0; k < 4; k++) if (!p[2 + k].isEmpty()) soft.put(new Key[]{Key.SK_NW, Key.SK_NE, Key.SK_SW, Key.SK_SE}[k], p[2 + k]); return new Page(id, OURS, p[0], Kind.LIST, List.copyOf(e), Integer.parseInt(p[1]), Collections.unmodifiableMap(new TreeMap<>(soft))); }
        for (Object w : all) {
            String n = String.valueOf(call(w, "getWidgetName")); if (title.isEmpty() && n.toLowerCase(Locale.ROOT).startsWith("title")) title = text(w);
            if (is(w, "AbstractSoftKeyWidget")) { if (!Boolean.TRUE.equals(call(w, "isEnabled"))) continue; String t = text(w), c = n.toUpperCase(Locale.ROOT); for (Key k : new Key[]{Key.SK_NW, Key.SK_NE, Key.SK_SW, Key.SK_SE}) if (c.contains(k.name().replace("_", "")) && !t.isEmpty()) soft.put(k, t); }
            else if (main == null) { kind = is(w, "AbstractWizardWidget") ? Kind.RING : is(w, "MenuWidgetD4") || is(w, "MenuWidgetInfiniteD4") || is(w, "MenuWidgetRoutePlanD4") ? Kind.LIST : is(w, "AbstractRotaryWidget") ? Kind.DIAL : w.getClass().getSimpleName().contains("Speller") ? Kind.INPUT : Kind.NOTE; if (kind != Kind.NOTE) main = w; }
        }
        List<Entry> e = new ArrayList<>(); int sel = -1; if (kind == Kind.LIST) sel = list(main, e); if (kind == Kind.RING) sel = ring(main, e); if (kind == Kind.LIST && e.isEmpty()) kind = Kind.NOTE;
        String odd = kind != Kind.NOTE ? "" : all.stream().filter(w -> !w.getClass().getName().startsWith("a6.")).map(w -> w.getClass().getSimpleName()).filter(n -> !SHOWS.matcher(n).matches()).distinct().sorted().collect(java.util.stream.Collectors.joining(", "));
        return new Page(id, s.screenId() == id ? s.screenName() : "", title, kind, List.copyOf(e), sel, Collections.unmodifiableMap(new TreeMap<>(soft)), odd);
    }
    /** the rows the knob can stop at, in order; a list widget brings several, lines of plain text do not count. Returns the selected one */
    private static int list(Object menu, List<Entry> to) throws ReflectiveOperationException {
        if (is(menu, "MenuWidgetInfiniteD4")) return lines(menu, to); if (is(menu, "MenuWidgetRoutePlanD4")) return route(menu, to);
        int at = (Integer) field(menu, "focusedDisplayLine"), sel = -1; Method item = find(menu.getClass(), "getMenuItem", int.class); Object on1 = at < 0 ? null : item.invoke(menu, at); int inside = 0; while (on1 != null && at - inside - 1 >= 0 && item.invoke(menu, at - inside - 1) == on1) inside++;      // which of its rows
        for (Object w : kids(menu)) { if (!is(w, "MenuItem") || !Boolean.TRUE.equals(call(w, "isVisible"))) continue; int rows = (Integer) call(w, "getNumberOfRows"); Object model = is(w, "AbstractMultilineWidget") ? field(w, "model") : null; Method on = find(w.getClass(), "isEnabled", int.class), stop = find(w.getClass(), "isFocusable", int.class);
            for (int r = 0; r < rows; r++) { if (!(Boolean) stop.invoke(w, r)) continue; if (w == on1 && r == inside) sel = to.size(); to.add(new Entry(model == null ? text(w) : row(w, model, r), (Boolean) on.invoke(w, r))); } } return sel < 0 && to.size() == 1 ? 0 : sel;
    }
    /** a long menu that counts the lines of all its parts itself, and knows how many there really are */
    private static int lines(Object menu, List<Entry> to) throws ReflectiveOperationException {
        int at = (Integer) field(menu, "arrayStart") + (Integer) field(menu, "currPos"), n = (Integer) field(menu, "noOfDisplayLines"), sel = -1; Method item = find(menu.getClass(), "getMenuItem", int.class), line = find(menu.getClass(), "getMenuItemLine", int.class);
        for (int i = 0; i < n; i++) { Object w = item.invoke(menu, i); if (w == null) continue; int r = (Integer) line.invoke(menu, i); if (!(Boolean) find(w.getClass(), "isFocusable", int.class).invoke(w, r)) continue; Object model = is(w, "AbstractMultilineWidget") ? field(w, "model") : null; String t = model == null ? text(w) : row(w, model, r); if (model != null && t.equals("row " + (r + 1))) continue;      // reserved for data that is not there; the knob does not go there
            if (i == at) sel = to.size(); to.add(new Entry(t, (Boolean) find(w.getClass(), "isEnabled", int.class).invoke(w, r))); } return sel;
    }
    /** the route: below each of its points there is a place where the knob stops to add a destination */
    private static int route(Object menu, List<Entry> to) throws ReflectiveOperationException {
        int at = (Integer) field(menu, "focusedDisplayLine"), line = 0, sel = -1;
        for (Object w : kids(menu)) { if (!is(w, "MenuItem") || !Boolean.TRUE.equals(call(w, "isVisible"))) continue; int from = line; line += (Integer) call(w, "getNumberOfRows"); if (!(Boolean) find(w.getClass(), "isFocusable", int.class).invoke(w, 0)) continue; boolean point = is(w, "ListWidget") || is(w, "ActionDoubleLineWidget"); if (at >= from && at < line) sel = to.size(); to.add(new Entry(point ? "(route point)" : text(w), (Boolean) find(w.getClass(), "isEnabled", int.class).invoke(w, 0))); if (point) { if (at == line) sel = to.size(); line++; to.add(new Entry("(add a destination)", true)); } }
        return sel;
    }
    /** what a row of a list shows: a text from its data; else, for rows that are on the screen, what is drawn there */
    private static String row(Object list, Object model, int r) {
        try { int n = (Integer) call(model, "getMaxColumns"); Method cell = find(model.getClass(), "getCell", int.class, int.class); for (int c = 0; c < n; c++) { Object x = cell.invoke(model, r, c); if (x != null && call(x, "getText") instanceof String t && !t.isBlank()) return clean(t); } } catch (ReflectiveOperationException | RuntimeException e) { }
        List<Object> cells = kids(list).stream().filter(w -> is(w, "AbstractCellWidget")).toList(); int per = period(cells), at = fieldOr(list, "lineOffset") instanceof Integer o ? r - o : r;      // the same few cells again for each visible row
        if (at >= 0) for (int c = at * per; c < (at + 1) * per && c < cells.size(); c++) if (is(cells.get(c), "LabelCellWidget") && fieldOr(cells.get(c), "text") instanceof String t && !t.isBlank()) return clean(t); return "row " + (r + 1);
    }
    private static int period(List<Object> cells) { for (int p = 1; p < cells.size(); p++) { boolean same = cells.size() % p == 0; for (int i = p; same && i < cells.size(); i++) same = cells.get(i).getClass() == cells.get(i - p).getClass(); if (same) return p; } return Math.max(1, cells.size()); }
    private static int ring(Object ring, List<Entry> to) throws ReflectiveOperationException { int at = (Integer) field(ring, "focusedPosition"), sel = -1, i = -1; for (Object w : kids(ring)) { i++; if (!is(w, "AbstractButtonWidget") || !Boolean.TRUE.equals(call(w, "isVisible"))) continue; if (i == at) sel = to.size(); to.add(new Entry(text(w), Boolean.TRUE.equals(call(w, "isEnabled")))); } return sel; }

    /** the text of a widget: its own, or what its visible parts say */
    private static String text(Object w) {
        if (is(w, "AbstractSoftKeyWidget")) for (Object k : kids(w)) if (Boolean.TRUE.equals(call(k, "isVisible"))) { String t = text(k); if (!t.isEmpty()) return t; }
        Object t = call(w, "getText"); if (!(t instanceof String s) || s.isBlank()) t = is(w, "LabelCellWidget") ? fieldOr(w, "text") : null; if (t instanceof String s && !s.isBlank()) return clean(s);
        if (is(w, "AbstractSoftKeyWidget")) return ""; for (Object k : kids(w)) if (Boolean.TRUE.equals(call(k, "isVisible"))) { String x = text(k); if (!x.isEmpty()) return x; } return "";
    }
    static String clean(String s) { return s.replaceAll("\\s+", " ").strip(); }
    private static void visible(Object w, List<Object> to, int depth) { if (depth > 16 || Boolean.FALSE.equals(call(w, "isVisible"))) return; to.add(w); for (Object k : kids(w)) visible(k, to, depth + 1); }
    private static List<Object> kids(Object w) { return call(w, "getChildren") instanceof List<?> l ? new ArrayList<>(l) : List.of(); }
    /** by name, up the class hierarchy and its interfaces, because these are Audi's classes */
    private static boolean is(Object o, String simple) { for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) { if (c.getSimpleName().equals(simple)) return true; for (Class<?> i : c.getInterfaces()) if (i.getSimpleName().equals(simple)) return true; } return false; }
    private static Object call(Object o, String m) { try { return find(o.getClass(), m).invoke(o); } catch (ReflectiveOperationException | RuntimeException e) { return null; } }
    private static Method find(Class<?> c, String n, Class<?>... p) throws NoSuchMethodException { for (Class<?> k = c; k != null; k = k.getSuperclass()) try { Method m = k.getDeclaredMethod(n, p); m.setAccessible(true); return m; } catch (NoSuchMethodException e) { } return c.getMethod(n, p); }
    private static Object fieldOr(Object o, String f) { try { return field(o, f); } catch (ReflectiveOperationException e) { return null; } }
    private static Object field(Object o, String f) throws ReflectiveOperationException { for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) try { Field x = c.getDeclaredField(f); x.setAccessible(true); return x.get(o); } catch (NoSuchFieldException e) { } throw new NoSuchFieldException(f); }
}
