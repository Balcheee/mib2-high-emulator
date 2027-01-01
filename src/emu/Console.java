package emu;

import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.List;
import java.util.function.Supplier;
import javax.swing.*;
import javax.swing.Timer;
import emu.Keys.Key;

/** What the user sees and touches: the MMI screen with its four soft keys, the keys and the knob below it, and the lines that say what is
 *  running and what is not real. It only reports keys to the simulated key panel; what they do is decided by Audi's software. */
final class Console extends JPanel {
    private static String unreal() { return "Not real here: " + (Engine3D.on() && Engine3D.stopped() == null ? "" : "3D pictures, ") + "sound, car and radio data (demo values)"; }
    private static final int LONG_PRESS = 1000;
    private static final Color DARK = new Color(28, 28, 30), EDGE = new Color(90, 90, 95), LIGHT = new Color(225, 225, 225), LIT = new Color(200, 120, 0);
    private static final Map<Integer, Key> KEYBOARD = Map.of(KeyEvent.VK_ENTER, Key.KNOB, KeyEvent.VK_BACK_SPACE, Key.BACK, KeyEvent.VK_ESCAPE, Key.BACK, KeyEvent.VK_M, Key.MENU, KeyEvent.VK_1, Key.SK_NW, KeyEvent.VK_2, Key.SK_NE, KeyEvent.VK_3, Key.SK_SW, KeyEvent.VK_4, Key.SK_SE);

    /** what the window shows about the running software; made away from the window's own thread, because asking Audi's software can take time */
    record Look(String status, String counts, List<String> errors, Layer3D.Menu menu, String message) { }

    /** a key that is down: what holds it, and the clock for a long press */
    private record Down(boolean mouse, Timer clock) { }
    private final Supplier<Keys> keys; private final Map<Key, Down> down = new EnumMap<>(Key.class); private volatile BufferedImage picture; private Look look = new Look("Starting", " ", List.of(), null, "Preparing the unit copy...");
    /** the same question twice: in the middle of the screen as long as there is no firmware, and later in the corner */
    private final JButton choose = new JButton("Choose folder..."), firmware = new JButton("Firmware...");
    private final Screen screen = new Screen(); private final JLabel status = new JLabel("Starting"), counts = new JLabel(" "), fault = new JLabel(" "), unreal = new JLabel(unreal());

    /** for a unit that was given by an option and cannot be changed in the window */
    Console(Supplier<Keys> keys, Runnable restart) { this(keys, restart, null); }
    Console(Supplier<Keys> keys, Runnable restart, Runnable choose) {
        super(new BorderLayout()); this.keys = keys; firmware.setEnabled(choose != null); this.choose.addActionListener(e -> choose.run()); add(screen, BorderLayout.CENTER);
        JPanel row = new JPanel(new FlowLayout(FlowLayout.CENTER, 6, 6)); row.setBackground(DARK);
        for (Object[] b : new Object[][]{{Key.RADIO, "RADIO"}, {Key.MEDIA, "MEDIA"}, {Key.TEL, "TEL"}, {Key.NAV, "NAV"}, {Key.CAR, "CAR"}, {Key.TONE, "TONE"}, {Key.MENU, "MENU"}, {Key.BACK, "BACK"}}) row.add(new Pad((Key) b[0], (String) b[1], 0));
        row.add(new Pad(null, "LEFT", -1)); row.add(new Pad(Key.KNOB, "KNOB", 0)); row.add(new Pad(null, "RIGHT", 1));
        JButton again = new JButton("Restart"); again.setName("restart"); again.setFocusable(false); again.addActionListener(e -> restart.run());
        JPanel text = new JPanel(new GridLayout(4, 1)); text.add(status); text.add(unreal); text.add(counts); text.add(fault); fault.setForeground(new Color(190, 0, 0));
        JPanel bar = new JPanel(new BorderLayout(8, 0)); bar.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10)); bar.add(text, BorderLayout.CENTER); JPanel side = new JPanel(new GridLayout(0, 1, 0, 4)); side.add(again); if (choose != null) { firmware.setName("firmware"); firmware.setFocusable(false); firmware.setToolTipText("Start another firmware"); firmware.addActionListener(e -> choose.run()); side.add(firmware); } JPanel corner = new JPanel(new BorderLayout()); corner.add(side, BorderLayout.NORTH); bar.add(corner, BorderLayout.EAST); for (Component c : new Component[]{status, counts, fault}) c.setPreferredSize(new Dimension(100, c.getPreferredSize().height));
        JPanel south = new JPanel(new BorderLayout()); south.add(row, BorderLayout.NORTH); south.add(bar, BorderLayout.SOUTH); add(south, BorderLayout.SOUTH);
    }
    @Override public boolean requestFocusInWindow() { return screen.requestFocusInWindow(); }

    // ---- keys: each press is followed by exactly one release, whatever the mouse, the keyboard or the window does meanwhile
    private void press(Key k, boolean mouse) {
        Keys to = keys.get(); if (to == null) return; Down d = down.get(k); if (d != null) { if (!mouse || !d.mouse) return; release(k); }      // the mouse cannot press twice: Windows kept the first release to itself
        Timer t = new Timer(LONG_PRESS, e -> to.hold(k)); t.setRepeats(false); down.put(k, new Down(mouse, t)); to.press(k); t.start(); repaint();
    }
    private void release(Key k) { Down d = down.remove(k); if (d == null) return; d.clock.stop(); keys.get().release(k); repaint(); }
    private void turn(int steps) { Keys to = keys.get(); if (to != null) to.turn(steps); }

    // ---- what is shown
    /** a finished picture of the MMI screen; may be called from any thread */
    void picture(BufferedImage i) { picture = i; screen.repaint(); }
    /** there is a new 3D picture behind it */
    void refresh() { screen.repaint(); }
    /** something to say before the MMI runs, with or without the button that chooses a firmware; for the window's own thread */
    void notice(String text, boolean ask) { look = new Look("No MMI is running", " ", List.of(), null, text); line(status, look.status); choose.setVisible(ask); firmware.setEnabled(ask); screen.repaint(); }
    /** the MMI is about to start */
    void ready() { choose.setVisible(false); firmware.setEnabled(true); }
    void show(Starter s) { show(look(s)); }
    void show(Look l) { look = l; line(status, l.status); line(counts, l.counts); line(unreal, unreal()); line(fault, l.errors.isEmpty() ? " " : l.errors.size() + (l.errors.size() == 1 ? " fault: " : " faults, first: ") + l.errors.get(0)); screen.repaint(); }
    private static void line(JLabel l, String t) { if (t.equals(l.getText())) return; l.setText(t); l.setToolTipText(t.isBlank() ? null : t); }

    static Look look(Starter s) { return new Look(status(s), counts(s), s.errors(), Layer3D.menu(s), switch (s.state()) { case WAITING -> "The MMI is waiting for: " + s.waitingFor(); case FAILED -> "The MMI stopped: " + (s.errors().isEmpty() ? "no reason given" : s.errors().get(0)); default -> "Starting the MMI..."; }); }
    static String status(Starter s) {
        if (s == null) return "Starting"; String at = s.screenId() == 0 ? "" : "     Screen " + s.screenId() + "  " + s.screenName(); if (s.frozen()) return "The MMI is not reacting any more. Use Restart, or wait." + at;
        return switch (s.state()) { case RUNNING -> "Running: " + s.name() + " on PC Java, " + (System.getProperty("emu.addon") != null ? "with our add-on" : System.getProperty("emu.firmware") != null ? "from the folder " + System.getProperty("emu.firmware") : "Audi's original") + at; case STARTING -> "Starting" + at; case FAILED -> "Stopped"; case WAITING -> "The start-up is waiting for " + s.waitingFor() + at; };
    }
    /** how much the simulated car left open, what the car's software complained about and what was blocked; details are in the log */
    static String counts(Starter s) {
        if (s == null) return " "; Map<String, Integer> c = Guard.counts(); int blocked = 0; for (String k : new String[]{"network", "program", "outside", "wrong case", "not in the car"}) blocked += c.getOrDefault(k, 0);
        return s.unanswered().size() + " questions to the car unanswered, " + s.exceptions().size() + " faults reported by Audi's software, " + blocked + " accesses blocked";
    }

    /** the MMI screen; its four corners are the soft keys, where Audi writes their names */
    private final class Screen extends JComponent {
        private final Cursor hand = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR); private Key held;
        Screen() {
            setName("screen"); setPreferredSize(new Dimension(800, 480)); setFocusable(true); choose.setName("choose"); choose.setVisible(false); choose.setFont(new Font("Segoe UI", Font.PLAIN, 15)); add(choose);
            MouseAdapter m = new MouseAdapter() {
                @Override public void mousePressed(MouseEvent e) { Screen.this.requestFocusInWindow(); if (e.getButton() == MouseEvent.BUTTON1) { if (held != null) release(held); held = corner(e.getX(), e.getY()); if (held != null) press(held, true); } }
                @Override public void mouseReleased(MouseEvent e) { if (e.getButton() == MouseEvent.BUTTON1 && held != null) { release(held); held = null; } }
                @Override public void mouseMoved(MouseEvent e) { setCursor(corner(e.getX(), e.getY()) == null ? null : hand); }
                @Override public void mouseWheelMoved(MouseWheelEvent e) { turn(-e.getWheelRotation()); }
            }; addMouseListener(m); addMouseMotionListener(m); addMouseWheelListener(m);
            addKeyListener(new KeyAdapter() {
                @Override public void keyPressed(KeyEvent e) { if (e.getKeyCode() == KeyEvent.VK_RIGHT || e.getKeyCode() == KeyEvent.VK_UP) turn(1); else if (e.getKeyCode() == KeyEvent.VK_LEFT || e.getKeyCode() == KeyEvent.VK_DOWN) turn(-1); else if (KEYBOARD.containsKey(e.getKeyCode())) press(KEYBOARD.get(e.getKeyCode()), false); }
                @Override public void keyReleased(KeyEvent e) { if (KEYBOARD.containsKey(e.getKeyCode())) release(KEYBOARD.get(e.getKeyCode())); }
            });
            addFocusListener(new FocusAdapter() { @Override public void focusLost(FocusEvent e) { held = null; for (Key k : List.copyOf(down.keySet())) release(k); } });
        }
        @Override public void doLayout() { Dimension d = choose.getPreferredSize(); double s = scale(); choose.setBounds((int) ((getWidth() - 800 * s) / 2 + 60 * s), (int) ((getHeight() - 480 * s) / 2 + 300 * s), d.width + 20, d.height + 8); }
        private double scale() { return Math.min(getWidth() / 800.0, getHeight() / 480.0); }
        private Key corner(int px, int py) { double s = scale(), x = (px - (getWidth() - 800 * s) / 2) / s, y = (py - (getHeight() - 480 * s) / 2) / s; boolean top = y >= 0 && y < 58, low = y >= 385 && y < 432, left = x >= 0 && x < 215, right = x >= 585 && x < 800; return top && left ? Key.SK_NW : top && right ? Key.SK_NE : low && left ? Key.SK_SW : low && right ? Key.SK_SE : null; }
        @Override protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create(); g.setColor(Color.BLACK); g.fillRect(0, 0, getWidth(), getHeight()); double s = scale(); g.translate((getWidth() - 800 * s) / 2, (getHeight() - 480 * s) / 2); g.scale(s, s); g.clipRect(0, 0, 800, 480);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC); g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON); Font f = new Font("Segoe UI", Font.PLAIN, 15); BufferedImage i = picture;
            if (i != null && !look.status.equals("Stopped")) { Layer3D.paint(g, look.menu, f); g.drawImage(i, 0, 0, null); } else { g.setColor(Color.LIGHT_GRAY); g.setFont(f); paragraph(g, look.message); } g.dispose();
        }
        private void paragraph(Graphics2D g, String text) {
            int y = 150; FontMetrics m = g.getFontMetrics();
            for (String part : text.split("\n")) { StringBuilder l = new StringBuilder(); for (String x : part.split(" ")) { if (l.length() > 0 && m.stringWidth(l + " " + x) > 680) { g.drawString(l.toString(), 60, y); y += 24; l.setLength(0); } l.append(l.isEmpty() ? "" : " ").append(x); } g.drawString(l.toString(), 60, y); y += 32; }
        }
    }

    /** one key of the console, the knob, or an arrow that turns the knob by one step */
    private final class Pad extends JComponent {
        private final Key key; private final String label; private final int step;
        Pad(Key k, String l, int steps) {
            key = k; label = l; step = steps; setName(k == null ? l : k.name()); setFocusable(false); boolean knob = k == Key.KNOB; setPreferredSize(knob ? new Dimension(64, 64) : steps != 0 ? new Dimension(28, 44) : new Dimension(64, 34));
            setToolTipText(knob ? "Click or Enter to press, mouse wheel or arrow keys to turn" : k == Key.BACK ? "Backspace" : k == Key.MENU ? "M" : steps != 0 ? "Turn the knob by one step" : null);
            MouseAdapter m = new MouseAdapter() {
                @Override public void mousePressed(MouseEvent e) { screen.requestFocusInWindow(); if (e.getButton() != MouseEvent.BUTTON1) return; if (key == null) turn(step); else press(key, true); }
                @Override public void mouseReleased(MouseEvent e) { if (e.getButton() == MouseEvent.BUTTON1 && key != null) release(key); }
                @Override public void mouseWheelMoved(MouseWheelEvent e) { turn(-e.getWheelRotation()); }
            }; addMouseListener(m); if (knob || steps != 0) addMouseWheelListener(m);
        }
        @Override protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create(); g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON); g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON); int w = getWidth(), h = getHeight(); boolean on = key != null && down.containsKey(key);
            if (key == Key.KNOB) { g.setPaint(new GradientPaint(0, 0, new Color(120, 120, 125), 0, h, new Color(35, 35, 38))); g.fillOval(2, 2, w - 5, h - 5); g.setColor(on ? LIT : new Color(60, 60, 64)); g.fillOval(11, 11, w - 23, h - 23); g.setColor(EDGE); g.drawOval(11, 11, w - 23, h - 23); }
            else if (step != 0) { int a = step > 0 ? 8 : w - 8, b = step > 0 ? w - 6 : 6; g.setColor(LIGHT); g.fillPolygon(new int[]{a, a, b}, new int[]{h / 2 - 9, h / 2 + 9, h / 2}, 3); }
            else { g.setColor(on ? LIT : new Color(50, 50, 54)); g.fillRoundRect(0, 0, w - 1, h - 1, 8, 8); g.setColor(EDGE); g.drawRoundRect(0, 0, w - 1, h - 1, 8, 8); g.setColor(LIGHT); g.setFont(new Font("Segoe UI", Font.BOLD, 12)); FontMetrics f = g.getFontMetrics(); g.drawString(label, (w - f.stringWidth(label)) / 2, (h + f.getAscent() - f.getDescent()) / 2); }
            g.dispose();
        }
    }
}
