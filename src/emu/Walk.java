package emu;

import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;
import emu.Keys.Key;

/** Goes through the menus like a person, with keys only: turns to every entry, presses it, looks at what happens and goes back. A soft key is
 *  pressed once for each title and name it is shown with. Every fault that happens in between ends up on a line. */
public final class Walk {
    /** OPENS another screen; CHANGES something on this one; SAME: nothing to see; GREY: switched off and does nothing; EMPTY: a page with nothing
     *  to choose; NO_WAY_BACK: the Back key does nothing there; FAULT; FROZEN; SKIPPED: on purpose, the note says why */
    public enum Result { OPENS, CHANGES, SAME, GREY, EMPTY, NO_WAY_BACK, FAULT, FROZEN, SKIPPED }
    /** entries in brackets are not on the screen: (start), (dial), (knob), (back) = Back does not simply return, (on the way), (end) */
    public record Step(String path, String entry, Result result, int screen, String name, String note) {
        @Override public String toString() { return path + " > " + entry + " : " + result + (screen > 0 ? " " + screen + " " + name : "") + (note.isEmpty() ? "" : "  [" + note + "]"); }
    }
    private record Rule(int screen, String entry, String why) { }
    /** how a menu is reached: from the area's first screen through these entries (a number) or soft keys, and the screen that each one opens (0: not known) */
    record Way(List<Object> moves, List<Integer> screens, String text) {
        Way(List<Object> moves, String text) { this(moves, Collections.nCopies(moves.size(), 0), text); }
        Way with(Object m, String t, int screen) { List<Object> l = new ArrayList<>(moves); l.add(m); List<Integer> s = new ArrayList<>(screens); s.add(screen); return new Way(l, s, text + " > " + t); }
        Way up() { return new Way(moves.subList(0, moves.size() - 1), screens.subList(0, moves.size() - 1), text.substring(0, text.lastIndexOf(" > "))); }
        /** the name of a move, as it is on the screen */ String name(int i) { return text.split(" > ")[i + 1]; }
        Object last() { return moves.get(moves.size() - 1); } String name() { return text.substring(text.lastIndexOf(" > ") + 3); }
    }
    /** something still to do: a menu from this entry on, or ALL of it with its soft keys, or PRESS the soft key that is the last move, or try BACK there */
    record Left(Way way, int from) {
        @Override public String toString() { return way.moves.stream().map(String::valueOf).collect(Collectors.joining(",")) + "\t" + way.screens.stream().map(String::valueOf).collect(Collectors.joining(",")) + "\t" + way.text + "\t" + from; }
        static Left read(String l) { String[] p = l.split("\t"); List<Object> m = new ArrayList<>(); for (String x : p[0].split(",")) if (!x.isEmpty()) m.add(x.matches("\\d+") ? (Object) Integer.valueOf(x) : Key.valueOf(x)); List<Integer> s = new ArrayList<>(); for (String x : p[1].split(",")) if (!x.isEmpty()) s.add(Integer.valueOf(x)); return new Left(new Way(m, s, p[2]), Integer.parseInt(p[3])); }
    }
    static final int PRESS = -1, ALL = -2, BACK = -3;
    /** DONE; LOST: this menu cannot be reached any more; STOP: time is up or the MMI hangs */
    private enum Done { DONE, LOST, STOP }

    /** the MMI as the walk sees it */
    interface Mmi {
        Page page() throws Exception; /** the screen once it has come to rest */ Page settle() throws Exception; void key(Key k); /** turn the knob, and the screen after that */ Page turn(int by) throws Exception;
        /** a number that is another one when the picture is */ int picture(); /** faults since the last call, each one every time it happens */ List<String> news(); boolean frozen(); /** stopped for good */ boolean gone(); long clock();
    }

    private static final int ROWS = 12, DEPTH = 9; private static final String GONE = "this menu cannot be reached again, not even after a fresh start", BROKE = "# the walk broke off: ";
    private final Mmi m; private final List<Rule> leaveOut = new ArrayList<>(); private final List<String[]> known = new ArrayList<>(); private final List<Step> steps = new ArrayList<>(); private final List<Left> left = new ArrayList<>(); private final Set<Integer> seen = new TreeSet<>(); private final Set<String> softSeen = new TreeSet<>(), told = new HashSet<>();
    private Key[] start; private int home; private long until; /** after STOP: whether the entry has to be pressed again */ private boolean again;

    Walk(Mmi m, Path leaveOut) throws Exception {
        this.m = m; for (String l : Files.readAllLines(leaveOut)) { if (l.isBlank() || l.startsWith("#")) continue; String[] p = l.split("\\s*\\|\\s*", 3); if (p[0].strip().equals("!")) known.add(new String[]{p[1], p[2]}); else this.leaveOut.add(new Rule(Integer.parseInt(p[0].strip()), p[1], p[2])); }
    }
    public List<Step> steps() { return List.copyOf(steps); }
    List<Left> left() { return List.copyOf(left); }
    public boolean finished() { return left.isEmpty() && !steps.isEmpty(); }

    // ---- one round: a walk on a freshly started MMI, going on with what the round before has left over
    public record Round(String head, List<String> lines, List<String> left) { }
    public static Round round(Mmi m, Path leaveOut, String area, int seconds, List<String> old, List<String> before) throws Exception {
        Walk w = new Walk(m, leaveOut); List<String> l = new ArrayList<>(before);
        try { if (old.isEmpty()) w.area(area, seconds); else { w.know(old.get(0)); w.goOn(area, seconds, old.subList(1, old.size()).stream().map(Left::read).toList()); } } catch (Throwable t) { t.printStackTrace(); l.add(BROKE + t); }
        for (Step x : w.steps) if (!x.entry.startsWith("(start") || !l.contains(x.toString())) l.add(x.toString());
        List<String> rest = new ArrayList<>(); if (!w.left.isEmpty()) { rest.add(w.known()); w.left.forEach(x -> rest.add(x.toString())); }
        long froze = l.stream().filter(x -> x.contains(" : " + Result.FROZEN)).count(), gone = l.stream().filter(x -> x.contains(GONE)).count();
        return new Round(!rest.isEmpty() ? "NOT FINISHED: " + w.left.size() + " menus left for a fresh start" : l.stream().anyMatch(x -> x.startsWith(BROKE)) ? "NOT FINISHED: the walk broke off, see below" : froze > 0 ? "NOT FINISHED: the MMI froze at " + froze + " entries, and what is behind them is not walked"
            : gone > 0 ? "NOT FINISHED: " + gone + " menus cannot be reached again" : l.stream().noneMatch(x -> x.contains(" : ")) ? "NOT FINISHED: nothing to press on the first screen" : "FINISHED", l, rest);
    }
    /** what a later round has to know: the first screen, the screens and the soft keys that are done */
    String known() { return home + "\t" + seen.stream().map(String::valueOf).collect(Collectors.joining(",")) + softSeen.stream().map(x -> "\t" + x).collect(Collectors.joining()); }
    void know(String l) { String[] p = l.split("\t"); home = Integer.parseInt(p[0]); if (p.length > 1) for (String x : p[1].split(",")) if (!x.isEmpty()) seen.add(Integer.valueOf(x)); for (int i = 2; i < p.length; i++) softSeen.add(p[i]); }

    // ---- hands and eyes
    void key(Key k) { m.key(k); }
    Page settle() throws Exception { return m.settle(); }
    /** a turn to the right goes down in lists; Audi's own software goes up */
    static volatile boolean down;
    /** turn the knob until this entry is selected, or until turning does not help any more */
    Page select(int want) throws Exception {
        Page p = m.page(); for (int idle = 0, n = 0; p.selected() != want && idle < 3 && n < 300; n++) { int was = p.selected(), by = p.kind() == Page.Kind.LIST ? (down ? want - was : was - want) : 1; p = m.turn(Math.max(-5, Math.min(5, by))); idle = p.selected() == was ? idle + 1 : 0; }      // a ring goes round, so one direction reaches everything
        return m.settle();
    }
    static Result judge(Page before, Page after, boolean pictureChanged, List<String> faults, boolean frozen, boolean enabled) {
        if (frozen) return Result.FROZEN; if (!faults.isEmpty()) return Result.FAULT; if (after.id() != before.id()) return Result.OPENS; if (pictureChanged || !after.entries().equals(before.entries())) return Result.CHANGES; return enabled ? Result.SAME : Result.GREY;
    }
    /** faults without those that the emulator is known to cause, and the reasons for the known ones */
    List<String> unknown(List<String> f) { return f.stream().filter(x -> known.stream().noneMatch(k -> x.contains(k[0]))).distinct().toList(); }
    String reasons(List<String> f) { return String.join("; ", known.stream().filter(k -> f.stream().anyMatch(x -> x.contains(k[0]))).map(k -> k[1]).distinct().toList()); }
    private boolean late() { return m.clock() > until || m.frozen() || m.gone(); }
    private void add(Way w, String entry, Result r, Page p, String... notes) { steps.add(new Step(w.text, entry, r, p.id(), p.name(), Arrays.stream(notes).filter(x -> !x.isEmpty()).collect(Collectors.joining("; ")))); }
    /** a line of its own for faults that do not belong to an entry */
    private void report(Way w, String entry, Page p) { List<String> bad = unknown(m.news()); if (!bad.isEmpty()) add(w, entry, Result.FAULT, p, String.join("; ", bad)); told.addAll(bad); }
    /** faults while coming here again: only those that no line has yet, because these screens have been walked */
    private void passing(Way w, Page p) { List<String> bad = unknown(m.news()).stream().filter(told::add).toList(); if (!bad.isEmpty()) add(w, "(on the way)", Result.FAULT, p, String.join("; ", bad)); }

    // ---- the walk
    /** all menus that belong to one key, or to a key and a soft key ("MENU+SK_NE"); stops after so many seconds */
    public List<Step> area(String keys, int seconds) throws Exception {
        Way root = new Way(List.of(), keys); Page p = begin(keys, seconds); home = p.id(); report(root, "(start)", p); if (late()) left.add(new Left(root, ALL)); else menu(p, root, ALL); report(root, "(end)", m.page()); return steps;
    }
    /** go on with what an earlier round has left over */
    public List<Step> goOn(String keys, int seconds, List<Left> todo) throws Exception {
        Way root = new Way(List.of(), keys); report(root, "(start)", begin(keys, seconds));
        for (int i = 0; i < todo.size(); i++) {
            Left l = todo.get(i); boolean last = l.from == PRESS || l.from == BACK; Way to = last ? l.way.up() : l.way; Page p = late() ? null : go(to);
            if (l.from == BACK && p != null && i == 0) { Page here = go(l.way); if (here == null && !late()) p = null; }
            if (p == null) { if (late() || i > 0) left.add(l); else gone(l); continue; } int done = steps.size();
            if (l.from == PRESS) { if (press(p, to, l.way.last(), l.way.name(), true) != Done.DONE && again) left.add(l); }
            else if (l.from == BACK) back(p, l.way, null); else menu(p, l.way, l.from);
            if (i == 0 && steps.size() == done && !late() && left.remove(l)) gone(l);      // it would come back for ever
        }
        report(root, "(end)", m.page()); return steps;
    }
    /** what cannot be done even after a fresh start, because the page depends on something that was changed before */
    private void gone(Left l) { steps.add(new Step(l.way.text, l.from == BACK ? "(back)" : "(rest)", Result.SKIPPED, 0, "", l.from == BACK ? "not tried: this page does not open after a fresh start" : GONE)); }
    /** the area's first screen; an app that starts up shows "please wait" first */
    Page begin(String keys, int seconds) throws Exception {
        start = Arrays.stream(keys.split("\\+")).map(Key::valueOf).toArray(Key[]::new); until = m.clock() + seconds * 1_000_000_000L; Page p = enter(); for (int i = 0; i < 60 && p.entries().isEmpty() && p.soft().isEmpty(); i++) { Thread.sleep(300); p = m.settle(); } if (home == 0) home = p.id(); return p;
    }
    /** always by way of the main menu: pressed twice, a key can show a list that vanishes by itself */
    private Page enter() throws Exception { m.key(Key.MENU); Page p = m.settle(); for (Key k : start) { if (p.soft().containsKey(k)) softSeen.add(soft(p, k)); m.key(k); p = m.settle(); } return p; }
    private static String soft(Page p, Key k) { return p.title() + "|" + k + "|" + p.soft().get(k); }
    /** to a menu from the very beginning; null when that does not work any more. Some app keys open the place where one was last: when that is on
     *  the way, or has the soft key that the way begins with, the walk goes on from there */
    private Page go(Way way) throws Exception {
        for (int t = 0; t < 2 && !late(); t++) {
            Page p = enter(); int from = from(way, p); for (int i = 0; i < 4 && from < 0; i++) { m.key(i % 2 == 0 && start.length == 1 ? start[0] : Key.BACK); p = m.settle(); from = from(way, p); } if (from < 0) { passing(way, p); continue; }
            boolean ok = true; for (int i = from; i < way.moves.size() && ok; i++) { Object x = way.moves.get(i); int to = way.screens.get(i); if (x instanceof Integer n) { ok = select(n).selected() == n; if (!ok) break; m.key(Key.KNOB); } else m.key((Key) x); p = m.settle(); ok = to == 0 || p.id() == to; } passing(way, p); if (ok) return p;
        } return null;
    }
    /** the move to go on with from this screen, or -1 */
    private int from(Way way, Page p) { if (p.id() == home) return 0; for (int i = way.moves.size(); i > 0; i--) if (way.screens.get(i - 1) == p.id()) return i; return !way.moves.isEmpty() && way.screens.get(0) != 0 && way.moves.get(0) instanceof Key k && way.name(0).equals(p.soft().get(k)) ? 0 : -1; }
    /** this menu, if need be with the Back key or from the very beginning */
    private Page on(Page menu, Way way) throws Exception { Page at = m.page(); if (at.id() == menu.id()) return at; m.key(Key.BACK); at = m.settle(); passing(way, at); if (at.id() != menu.id()) at = go(way); return at == null || at.id() != menu.id() ? null : at; }

    /** false when time is up; what is not done then is in left */
    private boolean menu(Page p, Way way, int from) throws Exception {
        seen.add(p.id()); if (way.moves.size() >= DEPTH) { add(way, "*", Result.SKIPPED, p, "deeper than " + DEPTH + " levels"); return true; }
        if (from == ALL) {
            List<Way> mine = new ArrayList<>(); for (Map.Entry<Key, String> k : p.soft().entrySet()) if (softSeen.add(soft(p, k.getKey()))) { Rule r = null; for (Rule x : leaveOut) if (x.screen == p.id() && x.entry.equals(k.getValue())) r = x; if (r != null) add(way, k.getValue(), Result.SKIPPED, p, r.why); else mine.add(way.with(k.getKey(), k.getValue(), 0)); }      // the same soft keys come again on the screens they open
            for (int i = 0; i < mine.size(); i++) { Way k = mine.get(i); Done d = press(p, way, k.last(), k.name(), true); if (d == Done.LOST) left.add(new Left(k, PRESS)); if (d == Done.STOP) { for (int j = again ? i : i + 1; j < mine.size(); j++) left.add(new Left(mine.get(j), PRESS)); left.add(new Left(way, 0)); return false; } }
        }
        int n = p.entries().size(); if (from <= 0 && n == 0) {
            Page at = on(p, way); if (at == null || late()) { left.add(new Left(way, 0)); return !late(); }
            if (p.kind() == Page.Kind.INPUT) add(way, "(letters)", Result.SKIPPED, p, "entering text is not walked"); else if (p.kind() != Page.Kind.DIAL && p.odd().isEmpty()) add(way, "(nothing to choose)", Result.EMPTY, p);
            else { passing(way, at); int was = m.picture(); m.turn(1); m.settle(); boolean moves = m.picture() != was; m.turn(-1); m.settle(); if (!moves) { m.turn(-1); m.settle(); moves = m.picture() != was; m.turn(1); m.settle(); } List<String> bad = unknown(m.news()); told.addAll(bad); add(way, p.kind() == Page.Kind.DIAL ? "(dial)" : "(knob)", m.frozen() ? Result.FROZEN : !bad.isEmpty() ? Result.FAULT : moves ? Result.CHANGES : Result.SAME, p, String.join("; ", bad), p.odd().isEmpty() ? "" : "not understood: " + p.odd()); }
            return true;
        }
        for (int i = Math.max(0, from); i < n; i++) {
            if (n > ROWS && i >= 10 && i < n - 1) { add(way, "rows 11 to " + (n - 1), Result.SKIPPED, p, "long list, only the first 10 and the last are walked"); i = n - 1; }
            Page.Entry e = p.entries().get(i); Rule r = null; for (Rule x : leaveOut) if (x.screen == p.id() && (x.entry.equals("*") || x.entry.equals(e.text()))) r = x; if (r != null) { add(way, e.text(), Result.SKIPPED, p, r.why); continue; }
            Done d = press(p, way, i, e.text(), e.enabled()); if (d == Done.LOST) { left.add(new Left(way, i)); return true; } if (d == Done.STOP) { int next = again ? i : i + 1; if (next < n) left.add(new Left(way, next)); return false; }
        }
        return true;
    }
    /** one entry or soft key: press, look, put it back or walk what has opened */
    private Done press(Page menu, Way way, Object move, String text, boolean enabled) throws Exception {
        again = true; if (late()) return Done.STOP; Page at = on(menu, way); if (late()) return Done.STOP; if (at == null) return Done.LOST; passing(way, at);
        if (move instanceof Integer i) {
            at = select(i); if (at.selected() != i) { at = go(way); if (late()) return Done.STOP; if (at == null || at.id() != menu.id()) return Done.LOST; at = select(i); }      // something is still open here: come again from the start
            if (late()) return Done.STOP; if (at.selected() != i) { List<String> bad = unknown(m.news()); add(way, text, bad.isEmpty() ? Result.SKIPPED : Result.FAULT, at, String.join("; ", bad), "the knob does not get to this entry"); again = false; return Done.DONE; } if (text.startsWith("row ")) text = at.entries().get(i).text();
        }
        List<String> all = new ArrayList<>(m.news()); int was = m.picture(); m.key(move instanceof Key k ? k : Key.KNOB); Page now = m.settle(); again = false; all.addAll(m.news()); boolean changed = m.picture() != was, frozen = m.frozen(); String note = "";
        if (now.id() == menu.id() && !frozen && move instanceof Integer && changed) {      // pressing again puts it back: a tick and an opened choice at once, a time after the hours and the minutes
            for (int t = 0, last = was; t < 6 && m.picture() != was && m.picture() != last && m.page().id() == menu.id(); t++) { last = m.picture(); m.key(Key.KNOB); m.settle(); } all.addAll(m.news()); if (m.picture() != was) note = "stays changed";
        }
        List<String> bad = unknown(all); told.addAll(bad); Way there = way.with(move, text, now.id()); String known = reasons(all); boolean same = now.id() == menu.id(); String above = same ? "" : elsewhere(now);
        add(way, text, judge(at, now, changed, bad, frozen, enabled), now, String.join("; ", bad), known, note, above); if (frozen) return Done.STOP; if (same || !above.isEmpty()) return late() ? Done.STOP : Done.DONE;
        if (late()) { seen.add(now.id()); left.add(new Left(there, ALL)); left.add(new Left(there, BACK)); return Done.STOP; }
        boolean on = menu(now, there, ALL); again = false; if (!on || late()) { left.add(new Left(there, BACK)); return Done.STOP; }
        if (!back(menu, there, now)) return Done.STOP; again = false; return late() ? Done.STOP : Done.DONE;
    }
    /** why the walk does not go on from this screen, or nothing */
    private String elsewhere(Page now) { for (Rule x : leaveOut) if (x.screen == now.id() && x.entry.equals("=")) return now.id() == home ? "back at the start of this area" : x.why; return seen.contains(now.id()) ? "walked above" : ""; }
    /** try the Back key on the screen at the end of this way; a line only when it does not simply return to the menu. False when time is up */
    private boolean back(Page menu, Way there, Page page) throws Exception {
        Page here = m.page(); if (page == null || here.id() != page.id()) { here = go(there); if (here == null || late()) { left.add(new Left(there, BACK)); return !late(); } }
        passing(there, here); int id = here.id(); m.key(Key.BACK); Page to = m.settle(); if (to.id() == id) { m.key(Key.BACK); to = m.settle(); } List<String> bad = unknown(m.news()); told.addAll(bad);
        if (m.frozen() || !bad.isEmpty() || to.id() == id || to.id() != menu.id()) add(there, "(back)", m.frozen() ? Result.FROZEN : !bad.isEmpty() ? Result.FAULT : to.id() == id ? Result.NO_WAY_BACK : Result.OPENS, to, String.join("; ", bad)); return !m.frozen();
    }

    // ---- the real one
    /** Audi's software in the emulator */
    static final class Live implements Mmi {
        private final Starter s; private volatile long changed = System.nanoTime(); private volatile int picture; private int read;
        Live(Starter s) {
            this.s = s; hgpc.Hwg.onSwap = () -> { BufferedImage i = hgpc.Hwg.screen; int[] row = new int[800]; int h = 1; for (int y = 0; y < 432; y++) { i.getRGB(0, y, 800, 1, row, 0, 800); h = 31 * h + Arrays.hashCode(row); } if (h != picture) { picture = h; changed = System.nanoTime(); } };      // without the status bar
            read = s.happened(); try { Object t = s.call(s.hmi(), "de.audi.atip.hmi.HMIService", "getHMITerminal", 0), l = s.call(t, "de.audi.tghu.hmi.view.HMITerminalImpl", "getLayout"); down = (Integer) s.call(l, "de.audi.tghu.hmi.view.Layout", "getRotationalDirection", 0) == 1; } catch (Throwable t) { }
        }
        /** -Demu.pictures=FOLDER keeps one picture of every page */
        private final String album = System.getProperty("emu.pictures"); private final Set<String> kept = new HashSet<>();
        private Page keep(Page p) throws Exception { if (album != null && kept.add(p.id() + p.title())) { Files.createDirectories(Path.of(album)); Shoot.picture(Path.of(album, p.id() + (p.id() == 1 ? "-" + p.title() : "") + ".png")); } return p; }
        @Override public Page page() throws Exception { return Page.read(s); }
        /** for a third of a second the same screen, the same picture and nothing left to do for Audi's software; or after six seconds */
        @Override public Page settle() throws Exception {
            long end = System.nanoTime() + 6_000_000_000L, since = System.nanoTime(); int id = s.screenId(); Thread.sleep(100);
            while (System.nanoTime() < end) { if (s.screenId() != id || s.working()) { id = s.screenId(); since = System.nanoTime(); } if (System.nanoTime() - Math.max(Math.max(changed, since), Engine3D.changed()) > 330_000_000L) break; Thread.sleep(15); } return keep(Page.read(s));
        }
        /** on our own start page MENU goes back and forth between the start page and the apps; a walk always wants the start page (tests/test_ui.py goes through the apps) */
        @Override public void key(Key k) { if (k == Key.MENU) try { Page p = Page.read(s); if (p.name().equals(Page.OURS) && !p.title().equals("Apps")) return; } catch (Exception e) { } s.keys().tap(k); }
        @Override public Page turn(int by) throws Exception { Page p = Page.read(s); int was = p.selected(); s.keys().turn(by); for (int i = 0; i < 25; i++) { Thread.sleep(20); p = Page.read(s); if (p.selected() != was) break; } return p; }
        @Override public int picture() { return picture; }
        @Override public List<String> news() { List<String> n = s.happenedAfter(read); read += n.size(); return n; }
        @Override public boolean frozen() { return s.frozen(); }
        @Override public boolean gone() { return s.state() == Starter.State.FAILED; }
        @Override public long clock() { return System.nanoTime(); }
    }
}
