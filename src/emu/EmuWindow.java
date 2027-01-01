package emu;

import java.awt.Graphics2D;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.UIManager;

/** Starts the emulator with its window. Without a firmware it asks for one first. */
public final class EmuWindow {
    private static final String QUESTION = "Choose the firmware update for your MMI: the unpacked folder that has metainfo2.txt and MMX2 in it.\n"
        + "The update is only read. What the emulator makes from it stays in its own folder on this PC and needs about 1.5 GB.";
    /** options that a restart has to keep */
    private static final List<String> KEPT = List.of("emu.firmware", "emu.car", "emu.name", "emu.title", "emu.flash", "emu.settle", "emu.3d");
    private static volatile Starter starter;
    private static volatile Console.Look look;
    private static JFrame frame;
    private static Console console;
    private static PrintStream log;

    public static void main(String[] a) throws Exception {
        Files.createDirectories(Path.of("logs")); log = new PrintStream(new FileOutputStream("logs/emulator.log", a.length > 0 && a[0].equals("again")), true); System.setOut(log); System.setErr(log);
        try { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()); } catch (Exception e) { /* then it looks like Java */ }
        boolean fixed = System.getProperty("emu.firmware") != null; SwingUtilities.invokeAndWait(() -> open(fixed));
        hgpc.Hwg.onSwap = () -> { BufferedImage s = hgpc.Hwg.screen, c = new BufferedImage(800, 480, BufferedImage.TYPE_INT_ARGB_PRE); Graphics2D g = c.createGraphics(); g.drawImage(s, 0, 0, null); g.dispose(); console.picture(c); };      // a copy, so the window never shows a half-drawn frame
        if (System.getProperty("emu.3d") == null) System.setProperty("emu.3d", "true"); Engine3D.shown = console::refresh;
        // Audi's software is asked on a thread of its own: if it hangs, the window must still be able to say so
        Thread t = new Thread(() -> { while (true) { Starter s = starter; if (s != null) look = Console.look(s); try { Thread.sleep(100); } catch (InterruptedException e) { return; } } }, "emu-look"); t.setDaemon(true); t.start();
        new Timer(100, e -> { Starter s = starter; Console.Look l = look; if (s == null || l == null) return; console.show(s.frozen() ? new Console.Look(Console.status(s), l.counts(), l.errors(), l.menu(), l.message()) : l); }).start();

        String grab = System.getProperty("grab"), pick = System.getProperty("emu.pick"); Path unit = Firmware.HERE.chosen(); String gone = Firmware.HERE.gone();
        if (unit != null) start(unit);
        else if (pick != null) take(Path.of(pick));
        else say(gone == null ? QUESTION : "The firmware that was chosen before is no longer there: " + gone + "\n" + QUESTION, true);
        if (grab != null) grab(grab);
    }

    private static void open(boolean fixed) {
        console = new Console(() -> { Starter s = starter; return s == null ? null : s.keys(); }, EmuWindow::restart, fixed ? null : EmuWindow::choose);
        frame = new JFrame(System.getProperty("emu.title", "MIB2 High emulator")); frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() { @Override public void windowClosing(WindowEvent e) { stop(); } @Override public void windowActivated(WindowEvent e) { console.requestFocusInWindow(); } });
        frame.setContentPane(console); frame.pack(); frame.setLocationRelativeTo(null); frame.setVisible(true);
    }

    private static void say(String text, boolean ask) { log.println("[emu] " + text); SwingUtilities.invokeLater(() -> console.notice(text, ask)); }

    // ---- which firmware

    private static void choose() {
        JFileChooser c = new JFileChooser(); c.setDialogTitle("Choose the unpacked firmware update (with metainfo2.txt and MMX2)"); c.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (c.showDialog(frame, "Choose") != JFileChooser.APPROVE_OPTION) return;
        Path p = c.getSelectedFile().toPath(); new Thread(() -> take(p), "emu-firmware").start();
    }

    private static void take(Path picked) {
        boolean running = starter != null;
        try {
            Path unit = Firmware.HERE.take(picked, s -> { if (!running) say(s + "...", false); });
            if (running && unit.toAbsolutePath().normalize().equals(Firmware.HERE.chosen())) return;
            Firmware.HERE.remember(unit); if (running) restart(); else start(unit);
        } catch (EmuException | RuntimeException e) {
            String m = e instanceof EmuException ? e.getMessage() : "Unexpected problem, see logs\\emulator.log: " + e; e.printStackTrace(log);
            if (running) SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(frame, m, "This firmware cannot be used", JOptionPane.ERROR_MESSAGE)); else say(m, true);
        }
    }

    // ---- start and end

    private static void start(Path unit) {
        try {
            if (Files.exists(unit.resolve("ifs/lsd.jxe"))) { say("Preparing " + Firmware.name(unit) + ". The first time this takes up to a minute...", false); StandIns.folderFor(Converter.jarFor(unit.resolve("ifs/lsd.jxe"), Path.of("out/conv"))); }
            SwingUtilities.invokeLater(() -> console.ready());
            starter = Starter.start(new Starter.Options(unit, System.getProperty("emu.name", "stock"), Path.of(System.getProperty("emu.car", "car/a6-2016.car")), 30));
        } catch (EmuException | RuntimeException | LinkageError e) {
            String m = e instanceof EmuException ? e.getMessage() : "Unexpected problem, see logs\\emulator.log: " + e; log.println("[emu] " + m); if (!(e instanceof EmuException)) e.printStackTrace(log);
            if (System.getProperty("grab") == null) JOptionPane.showMessageDialog(frame, m, "The emulator cannot start", JOptionPane.ERROR_MESSAGE); System.exit(1);
        }
    }

    private static void stop() { Starter s = starter; if (s != null) s.close(); System.exit(0); }

    /** Audi's code can only be started once per process, so a restart is a new process */
    private static void restart() {
        Starter s = starter; if (s != null) s.close();
        List<String> c = new ArrayList<>(List.of(System.getProperty("java.home") + "/bin/javaw", "@emu.args")); for (String k : KEPT) if (System.getProperty(k) != null) c.add("-D" + k + "=" + System.getProperty(k)); c.add("emu.EmuWindow"); c.add("again");
        try { new ProcessBuilder(c).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start(); } catch (IOException e) { e.printStackTrace(); } System.exit(0);
    }

    /** acceptance test (-Dgrab=name): wait until the start-up has ended one way or the other and the screen is still, save a picture of the window and what was reached */
    private static void grab(String to) throws Exception {
        long end = System.currentTimeMillis() + 40_000; while (starter != null && System.currentTimeMillis() < end && starter.state() == Starter.State.STARTING) Thread.sleep(50);
        int last = -1; long since = System.currentTimeMillis(); while (starter != null && System.currentTimeMillis() < end && System.currentTimeMillis() - since < 1500) { int n = starter.screenId(); if (n != last) { last = n; since = System.currentTimeMillis(); } Thread.sleep(50); }
        Thread.sleep(300); BufferedImage o = new BufferedImage(frame.getContentPane().getWidth(), frame.getContentPane().getHeight(), 1); SwingUtilities.invokeAndWait(() -> frame.getContentPane().printAll(o.createGraphics())); ImageIO.write(o, "png", new File(to + ".png"));
        Files.writeString(Path.of(to + ".txt"), starter == null ? "no firmware\n" : "pid " + ProcessHandle.current().pid() + "\nstate " + starter.state() + "\nscreen " + starter.screenId() + "\nseconds " + starter.seconds() + "\nerrors " + starter.errors() + "\nexceptions " + starter.exceptions().size() + "\nguard " + Guard.counts() + "\n");
        Thread.sleep(Integer.getInteger("hold", 0)); if (Boolean.getBoolean("grab.restart")) restart(); stop();
    }
}
