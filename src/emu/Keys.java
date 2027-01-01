package emu;

/** The keys and the knob of the centre console. They report to Audi's software through the key panel service, as the real ones do. */
public final class Keys {
    /** with the numbers of org.dsi.ifc.keypanel.Constants (KEY_DDS, KEY_BACK, ...) */
    public enum Key { KNOB(16), BACK(13), MENU(78), TONE(86), RADIO(15), MEDIA(1), TEL(3), NAV(4), CAR(6), SK_NW(8), SK_NE(11), SK_SW(9), SK_SE(12); final int code; Key(int c) { code = c; } }
    private static final int PANEL = 1, RELEASED = 0, PRESSED = 1, LONG = 3;      // KBD_FCC, KST_RELEASED, KST_PRESSED, KST_LONGPRESSED
    private final CarSim car;
    Keys(CarSim c) throws EmuException { car = c; c.prepare("DSIKeyPanel", "key2", 4); c.prepare("DSIKeyPanel", "encoder2", 4); }
    public void press(Key k) { key(k, PRESSED); }
    public void hold(Key k) { key(k, LONG); }
    public void release(Key k) { key(k, RELEASED); }
    public void tap(Key k) { synchronized (this) { press(k); release(k); } }
    /** steps to the right, or to the left when negative */
    public void turn(int steps) { if (steps != 0) car.event("DSIKeyPanel", 0, "encoder2", PANEL, Key.KNOB.code, steps, 0); }
    private void key(Key k, int state) { car.event("DSIKeyPanel", 0, "key2", PANEL, k.code, state, 0); }
}
