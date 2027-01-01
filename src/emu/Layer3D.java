package emu;

import java.awt.*;
import java.lang.reflect.Field;
import java.util.*;
import java.util.List;

/** What lies behind the menus, which leave that area see-through: the 3D picture, or a notice if there is none. */
public final class Layer3D {
    public record Menu(List<String> names, int selected) { }
    private static final String TERMINAL = "de.audi.tghu.hmi.view.mibhigh.integration3d.HMITerminalImplMIBHigh3D";

    /** the main menu's entries, from the object Audi puts in the 3D engine's place; null when the main menu is not shown */
    public static Menu menu(Starter s) {
        if (!s.screenName().equals("mainGroupsWizard")) return null;
        try {
            Object t = s.call(s.hmi(), "de.audi.atip.hmi.HMIService", "getHMITerminal", 0), w = s.call(t, TERMINAL, "get3DWizard"); String[] text = (String[]) get(w, "tooltipTexts"); int[] ids = (int[]) get(w, "allFunctions"), st = (int[]) get(w, "functionStates"); int focus = (Integer) get(w, "focusedFunction"), sel = -1;
            List<String> names = new ArrayList<>(); for (int i = 0; i < ids.length; i++) if ((st[i] & 1) != 0) { if (ids[i] == focus) sel = names.size(); names.add(text[i].replace('\n', ' ')); } return new Menu(names, sel);      // 1 = STATE_VISIBLE
        } catch (Throwable e) { return null; }
    }
    private static Object get(Object o, String f) throws ReflectiveOperationException { Field x = o.getClass().getDeclaredField(f); x.setAccessible(true); return x.get(o); }

    public static void paint(Graphics2D g, Menu m, Font font) {
        g.setColor(Color.BLACK); g.fillRect(0, 0, 800, 480); g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON); g.setFont(font.deriveFont(15f)); g.setColor(new Color(120, 120, 120));
        if (Engine3D.on() && Engine3D.stopped() == null) { java.awt.image.BufferedImage i = Engine3D.picture(); if (i != null) g.drawImage(i, 0, 0, null); return; }
        String note = m == null ? "3D picture (not shown in the emulator)" : "3D icons are not shown in the emulator"; g.drawString(note, 400 - g.getFontMetrics().stringWidth(note) / 2, m == null ? 245 : 360);
    }
}
