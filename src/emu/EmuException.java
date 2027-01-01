package emu;
/** A problem the user can act on; the message is shown to them as it is. */
public class EmuException extends Exception { public EmuException(String m) { super(m); } public EmuException(String m, Throwable c) { super(m, c); } }
