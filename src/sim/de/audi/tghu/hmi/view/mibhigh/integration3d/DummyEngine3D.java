package de.audi.tghu.hmi.view.mibhigh.integration3d;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.Vector;
import de.audi.atip.log.LogChannel;
import de.audi.tghu.hmi.view.mibhigh.integration3d.interfaces.IEngine3D;
import de.audi.tghu.hmi.view.mibhigh.integration3d.interfaces.IEngine3DListener;

/** Takes the place of Audi's class of the same name, which stands in for the 3D engine on a PC but never reports back.
 *  The real engine says when it is ready, when it has started to draw a view and when the change of view is finished; Audi's
 *  menus take no keys before that. This one draws nothing and reports at once, so it cannot show whether a 3D view works in the
 *  car: every view is noted, and one that is missing from Audi's own list of scenes is reported as a fault.
 *  Only Java classes the car has are used here. */
public class DummyEngine3D implements IEngine3D, Runnable {
    private static final int INSTEAD = 60207;      // the view the real engine shows for a number it does not know
    private IEngine3DListener listener; private int view; private boolean rendering; private Thread worker; private final Vector reports = new Vector();

    public synchronized void registerEngineListener(IEngine3DListener l) { listener = l; }
    public synchronized void initializeEngine(int displayable, boolean b, LogChannel log) { report(null); }
    public synchronized void enterView(int id) {
        view = id; String n = String.valueOf(id); emu.Guard.note("3D view not drawn", n); Map scenes = scenes();
        if (scenes != null && !scenes.containsKey(new Integer(id))) emu.Guard.fault("3D view ".concat(n).concat(" is not in the car's list of 3D scenes; the car would show view ").concat(String.valueOf(INSTEAD)).concat(" instead"));
    }
    public synchronized void startRendering(boolean animated) { rendering = true; report(new Integer(view)); }
    public synchronized void stopRendering() { rendering = false; }
    public synchronized boolean isRendering() { return rendering; }

    /** the list in the class that talks to the real 3D engine */
    private static Map scenes() { try { Field f = Class.forName("de.audi.tghu.hmi.view.mibhigh.integration3d.kanzi.KanziApplication").getDeclaredField("scenePaths"); f.setAccessible(true); return (Map) f.get(null); } catch (Exception e) { emu.Guard.fault("Audi's list of 3D scenes cannot be read, so 3D views are not checked: ".concat(e.toString())); return null; } }

    /** the real engine answers from a thread of its own, one report after the other; null = the engine is ready, a number = this view is shown */
    private void report(Integer id) { synchronized (reports) { reports.addElement(id == null ? (Object) "ready" : id); reports.notifyAll(); } if (worker == null) { worker = new Thread(this, "3D engine"); worker.setDaemon(true); worker.start(); } }
    public void run() {
        while (true) {
            Object r; synchronized (reports) { while (reports.isEmpty()) try { reports.wait(); } catch (InterruptedException e) { return; } r = reports.elementAt(0); reports.removeElementAt(0); }
            IEngine3DListener l; synchronized (this) { l = listener; } if (l == null) continue;
            try { if (r instanceof Integer) { int id = ((Integer) r).intValue(); l.renderingStarted(id); l.screenTransitionFinished(id, 0); } else l.initializationFinished(); } catch (Exception e) { e.printStackTrace(); }
        }
    }

    public void setLastmode(int m) { }
    public void setGlobalValues(int[][] v) { }
    public void startViewInitialization() { }
    public void finishViewInitialization(int i) { }
    public void exitView(int id) { }
    public void freeView(int id) { }
    public void setBoundingBox(int x, int y, int w, int h) { }
    public void setBoundingBoxEnabled(boolean b) { }
    public void printStatistic(int i) { }
    public void shutDownEngine() { }
    public void setLoadingGroup(int g, int[] v) { }
    public void freeLoadingGroup(int g) { }
    public void displayLoading(int v) { }
    public void storeMenuScreenshot(int a, int b, int c, int d, int e, int f, boolean g) { }
    public void setNight(boolean b) { }
    public void removeMenuScreenShot() { }
    public void setLanguage(String s) { }
    public void startBackgroundLoading(int i) { }
    public void printErrorDump() { }
    public void storeApplicationScreenshot(int a, int b, int[] c, int d) { }
    public void setDynamicDisplayablesCapturing(int[] a, int[][] b) { }
    public void storeScreenshot(int i) { }
    public void setCaptureMode(int[] a, int[] b) { }
    public void persistPreviews() { }
}
