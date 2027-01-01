package emu;

import java.io.IOException;

/**
 * Unpacks data compressed with LZO1Z, the kind of compression in the system image of the update.
 *
 * The data is a row of codes. A code either brings plain bytes or repeats bytes that were unpacked before: so many
 * bytes, from so far back. The two lowest bits of a repeat say how many plain bytes (0 to 3) follow it.
 */
final class Lzo {
    private final byte[] in, out;
    private final int inEnd, outStart;
    private int ip, op, last;

    private Lzo(byte[] in, int from, int length, byte[] out, int to) {
        this.in = in; this.out = out; ip = from; inEnd = from + length; op = outStart = to;
    }

    /** @return the number of bytes written to out */
    static int unpack(byte[] in, int from, int length, byte[] out, int to) throws IOException {
        if (from < 0 || length < 0 || from > in.length - length) throw damaged();
        Lzo z = new Lzo(in, from, length, out, to); z.run(); return z.op - to;
    }

    private void run() throws IOException {
        boolean afterPlain = false;                     // a small code means something else after a run of plain bytes ...
        boolean afterRepeat = false;                    // ... and after the 1 to 3 plain bytes behind a repeat
        int code = next();
        if (code > 17) {                                // only at the very beginning
            int n = code - 17; plain(n); afterPlain = n >= 4; afterRepeat = n < 4; code = next();
        }
        while (true) {
            if (code < 16 && !afterPlain && !afterRepeat) {
                plain((code == 0 ? 15 + more() : code) + 3); afterPlain = true; code = next(); continue;
            }
            if (code >= 64) {
                int back = code & 31;
                repeat(back >= 28 ? last : 1 + (back << 6) + (next() >> 2), (code >> 5) + 1);
            } else if (code >= 32) {
                int n = code & 31; if (n == 0) n = 31 + more();
                repeat(1 + back(), n + 2);
            } else if (code >= 16) {
                int n = code & 7; if (n == 0) n = 7 + more();
                int back = ((code & 8) << 11) + back();
                if (back == 0) return;                  // the end mark
                repeat(0x4000 + back, n + 2);
            } else if (afterPlain) {
                repeat(0x701 + (code << 6) + (next() >> 2), 3);
            } else {
                repeat(1 + (code << 6) + (next() >> 2), 2);
            }
            int n = in[ip - 1] & 3; plain(n);
            afterPlain = false; afterRepeat = n > 0; code = next();
        }
    }

    private int next() throws IOException { if (ip >= inEnd) throw damaged(); return in[ip++] & 255; }

    /** a long number: every 0 stands for 255, the first other byte ends it */
    private int more() throws IOException {
        int n = 0, b; while ((b = next()) == 0) { n += 255; if (n > out.length) throw damaged(); } return n + b;
    }

    private int back() throws IOException { int high = next(); return (high << 6) + (next() >> 2); }

    private void plain(int n) throws IOException {
        if (n > inEnd - ip || n > out.length - op) throw damaged();
        System.arraycopy(in, ip, out, op, n); ip += n; op += n;
    }

    /** byte by byte, because the repeated part may run into what it is just writing */
    private void repeat(int back, int n) throws IOException {
        if (back <= 0 || back > op - outStart || n > out.length - op) throw damaged();
        last = back; for (int i = 0; i < n; i++, op++) out[op] = out[op - back];
    }

    private static IOException damaged() { return new IOException("The compressed data is damaged."); }
}
