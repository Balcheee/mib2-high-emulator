package de.audi.tghu.hmi.view.mibhigh.integration3d.kanzi;

import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;

/** Takes the place of Audi's class of the same name, which talks to the 3D program through /dev/kanzi.
 *  This one hands the same messages to the 3D program in the emulator. */
public class FileIPC implements IPC, Runnable {
    private final File file; private MessageHandler handler;
    public FileIPC(File f) { file = f; }
    public String getConnectionParameter() { return file.getAbsolutePath(); }
    public void connect(MessageHandler h) { handler = h; emu.Engine3D.start(); Thread t = new Thread(this, "kanzi-answers"); t.setDaemon(true); t.start(); }
    public void writeMessage(Message m) { emu.Engine3D.toEngine(m.getId(), m.getData()); }
    public void run() {
        DataInputStream in = new DataInputStream(emu.Engine3D.answers());
        try { while (true) { int n = in.readInt(), id = in.readInt(); byte[] b = new byte[n]; in.readFully(b); handler.processMessage(new Message(id, b)); } } catch (IOException e) { emu.Guard.note("3D", "the connection to the 3D program has ended: " + e); }
    }
}
