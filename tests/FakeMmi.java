package emu;

import java.util.*;
import emu.Keys.Key;

/** A tiny pretend MMI for testing the walk itself: a few screens, faults planted at any moment, and a clock that moves with the keys. */
class FakeMmi implements Walk.Mmi {
    static final class Scr {
        final int id; final String title; final Page.Kind kind; final List<Page.Entry> rows = new ArrayList<>(); final List<Object> to = new ArrayList<>(); final Map<Key, Object[]> soft = new TreeMap<>(); Integer back; String odd = ""; final Map<String, String> faults = new HashMap<>();
        Scr(int id, String title, Page.Kind kind, Integer back) { this.id = id; this.title = title; this.kind = kind; this.back = back; }
        /** to: a screen number, "tick" (changes and changes back), "stuck" (changes for good), null (nothing happens), "freeze" */
        Scr row(String text, Object to) { rows.add(new Page.Entry(text, true)); this.to.add(to); return this; }
        Scr key(Key k, String text, int to) { soft.put(k, new Object[]{text, to}); return this; }
        /** when: enter, back, turn, turn N, press N, again N (the press that puts a value back) */
        Scr fault(String when, String text) { faults.put(when, text); return this; }
        Scr odd(String w) { odd = w; return this; }
    }
    final Map<Integer, Scr> all = new HashMap<>(); final Map<Key, Integer> apps = new HashMap<>(); final List<String> news = new ArrayList<>(); final Set<String> ticked = new HashSet<>(); int at, sel, dial, keys; boolean frozen; final List<String> seen = new ArrayList<>();
    FakeMmi add(Scr... s) { for (Scr x : s) all.put(x.id, x); return this; }
    private Scr now() { return all.get(at); }
    private void happen(String when) { String f = now().faults.get(when); if (f != null) news.add(f); }
    private void go(int id) { at = id; sel = 0; happen("enter"); }
    @Override public Page page() { Scr s = now(); Map<Key, String> soft = new TreeMap<>(); s.soft.forEach((k, v) -> soft.put(k, (String) v[0])); return new Page(s.id, "scr" + s.id, s.title, s.kind, List.copyOf(s.rows), s.rows.isEmpty() ? -1 : sel, soft, s.odd); }
    @Override public Page settle() { return page(); }
    @Override public Page turn(int by) {
        keys++; if (frozen) return page(); Scr s = now(); happen("turn");
        if (!s.rows.isEmpty()) { sel = s.kind == Page.Kind.RING ? Math.floorMod(sel + by, s.rows.size()) : Math.max(0, Math.min(s.rows.size() - 1, sel - by)); happen("turn " + sel); } else dial += by; return page();
    }
    @Override public void key(Key k) {
        keys++; if (frozen) return; Scr s = now();
        if (apps.containsKey(k)) { go(apps.get(k)); return; }
        if (k == Key.BACK) { if (s.back != null) { happen("back"); go(s.back); } return; }
        Object to; if (k == Key.KNOB) { if (s.rows.isEmpty()) return; seen.add(s.id + "/" + s.rows.get(sel).text()); to = s.to.get(sel); String t = s.id + "/" + sel; happen(ticked.contains(t) ? "again " + sel : "press " + sel); if ("tick".equals(to) && !ticked.remove(t)) ticked.add(t); if ("stuck".equals(to)) ticked.add(t + "/" + keys); } else to = s.soft.containsKey(k) ? s.soft.get(k)[1] : null;
        if (to instanceof Integer i) go(i); if ("freeze".equals(to)) frozen = true;
    }
    @Override public int picture() { return Objects.hash(at, sel, dial, ticked); }
    @Override public List<String> news() { List<String> n = List.copyOf(news); news.clear(); return n; }
    @Override public boolean frozen() { return frozen; }
    @Override public boolean gone() { return false; }
    @Override public long clock() { return keys * 1_000_000_000L; }
}
