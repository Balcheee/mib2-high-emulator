package emu.arm;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;

/**
 * One thread of an ARM processor (ARMv7, 32 bit instructions, VFPv3 for single numbers): as much of it as the unit's 3D
 * library uses. Threads share the memory. Code outside the memory, from HOST on, stands for functions written in Java.
 */
public final class Arm {
    public static final int HOST = 0xF0000000, STOP = 0xFFFFFFF0;
    private static final VarHandle I = MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.LITTLE_ENDIAN), S = MethodHandles.byteArrayViewVarHandle(short[].class, ByteOrder.LITTLE_ENDIAN), L = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);

    /** a function written in Java: takes its arguments from r0 to r3 and the stack, leaves its result in r0 */
    public interface Host { void call(Arm a) throws Exception; }

    public final byte[] m;
    public final int[] r = new int[16];
    public final int[] s = new int[64];                       // s0..s31; two of them make a double, up to d31
    public boolean n, z, c, v;
    private boolean fn, fz, fc, fv;
    private final Host[] host;
    public int pc;

    private final Translator translator; private final int low, high;

    Arm(byte[] memory, Host[] host, Translator translator, int low, int high) { m = memory; this.host = host; this.translator = translator; this.low = low; this.high = high; }

    // ---- memory
    public int w(int a) { return (int) I.get(m, a); }
    public void w(int a, int x) { I.set(m, a, x); }
    public int h(int a) { return (short) S.get(m, a) & 0xffff; }
    public void h(int a, int x) { S.set(m, a, (short) x); }
    public int b(int a) { return m[a] & 255; }
    public void b(int a, int x) { m[a] = (byte) x; }
    public long l(int a) { return (long) L.get(m, a); }
    public void l(int a, long x) { L.set(m, a, x); }

    public float f(int i) { return Float.intBitsToFloat(s[i]); }
    public void f(int i, float x) { s[i] = Float.floatToRawIntBits(x); }
    public double d(int i) { return Double.longBitsToDouble(s[2 * i] & 0xffffffffL | (long) s[2 * i + 1] << 32); }
    public void d(int i, double x) { long q = Double.doubleToRawLongBits(x); s[2 * i] = (int) q; s[2 * i + 1] = (int) (q >>> 32); }

    /** calls a function of the library and comes back when it has returned */
    public int call(int address, int... args) throws Exception {
        int lr = r[14], back = pc, sp = r[13]; int[] keep = {r[4], r[5], r[6], r[7], r[8], r[9], r[10], r[11]};
        if (args.length > 4) { r[13] = sp - 4 * (args.length - 4) & ~7; for (int i = 4; i < args.length; i++) w(r[13] + 4 * (i - 4), args[i]); }
        for (int i = 0; i < Math.min(4, args.length); i++) r[i] = args[i];
        r[14] = STOP; pc = address; run(); r[13] = sp; r[14] = lr; pc = back; System.arraycopy(keep, 0, r, 4, 8); return r[0];
    }

    private static final class Fault extends RuntimeException { Fault(String m, Throwable t) { super(m, t); } }

    private void run() throws Exception {
        while (true) {
            int at = pc;
            if (at < 0) { if (at == STOP) return; pc = r[14]; host(at).call(this); continue; }
            try {
                if (translator != null && at >= low && at < high) { int k = at - low >> 2; Code q = translator.table[k]; if (q == null) q = translator.find(at); if (q != Translator.NONE) { pc = q.go(this, at); if ((pc & 1) != 0) jump(pc); continue; } }
                step(w(at), at);
            } catch (IndexOutOfBoundsException e) { throw new Fault("no memory there, near " + Integer.toHexString(at) + ", " + dump(), e); }
        }
    }
    private Host host(int at) { int f = at - HOST >> 2; if (f < 0 || f >= host.length || host[f] == null) throw new Fault("jump to " + Integer.toHexString(at) + " from " + Integer.toHexString(r[14]), null); return host[f]; }

    // ---- for translated code
    /** calls what is at an address; the result is where it goes on, normally back */
    public int through(int to, int back) throws Exception {
        if (to < 0) { if (to == STOP) return to; pc = back; host(to).call(this); return pc; }
        if (to >= low && to < high) { int k = to - low >> 2; Code q = translator.table[k]; if (q == null) q = translator.find(to); if (q != Translator.NONE) return q.go(this, to); } return to;
    }
    /** one instruction by the interpreter */
    public void one(int i, int at) { step(i, at); }
    public int lost(int pc) { throw new Fault("translated code entered at " + Integer.toHexString(pc), null); }

    public String dump() { StringBuilder b = new StringBuilder("registers"); for (int i = 0; i < 15; i++) b.append(' ').append(Integer.toHexString(r[i])); return b.toString(); }
    private static Fault unknown(int i, int at) { return new Fault("unknown instruction " + Integer.toHexString(i) + " at " + Integer.toHexString(at), null); }

    private boolean passes(int cond) {
        return switch (cond) { case 0 -> z; case 1 -> !z; case 2 -> c; case 3 -> !c; case 4 -> n; case 5 -> !n; case 6 -> v; case 7 -> !v; case 8 -> c && !z; case 9 -> !c || z; case 10 -> n == v; case 11 -> n != v; case 12 -> !z && n == v; case 13 -> z || n != v; default -> true; };
    }

    private void jump(int to) { if ((to & 1) != 0) throw new Fault("Thumb code at " + Integer.toHexString(to), null); pc = to; }
    private void set(int d, int x) { if (d == 15) jump(x); else r[d] = x; }
    private void nz(int x) { n = x < 0; z = x == 0; }

    private boolean carry;                                    // what the shifter leaves over
    private int shift(int i, int x, int type, int by, boolean immediate) {
        carry = c;
        if (immediate) {
            if (by == 0) { if (type == 0) return x; if (type == 3) { carry = (x & 1) != 0; return x >>> 1 | (c ? 0x80000000 : 0); } by = 32; }
        } else if (by == 0) return x;
        switch (type) {
            case 0: if (by > 32) { carry = false; return 0; } carry = (x >>> 32 - by & 1) != 0; return by == 32 ? 0 : x << by;
            case 1: if (by > 32) { carry = false; return 0; } carry = (x >>> by - 1 & 1) != 0; return by == 32 ? 0 : x >>> by;
            case 2: if (by >= 32) { carry = x < 0; return x >> 31; } carry = (x >>> by - 1 & 1) != 0; return x >> by;
            default: by &= 31; int y = Integer.rotateRight(x, by); carry = y < 0; return y;
        }
    }
    private int operand(int i) {
        if ((i & 1 << 25) != 0) { int by = i >>> 7 & 30, x = Integer.rotateRight(i & 255, by); carry = by == 0 ? c : x < 0; return x; }
        int x = r[i & 15], type = i >>> 5 & 3; if ((i & 16) == 0) return shift(i, x, type, i >>> 7 & 31, true); if ((i & 15) == 15) x += 4; return shift(i, x, type, r[i >>> 8 & 15] & 255, false);
    }
    private int add(int a, int b, int in, boolean flags) { long u = (a & 0xffffffffL) + (b & 0xffffffffL) + in; int x = (int) u; if (flags) { nz(x); c = u >>> 32 != 0; v = ((a ^ x) & (b ^ x)) < 0; } return x; }

    private void step(int i, int at) {
        pc = at + 4; r[15] = at + 8; int cond = i >>> 28;
        if (cond != 14) { if (cond == 15) { special(i, at); return; } if (!passes(cond)) return; }
        switch (i >>> 25 & 7) {
            case 0: if ((i & 0x90) == 0x90) { extra(i, at); return; } if ((i & 0x01900000) == 0x01000000) { misc(i, at); return; } data(i); return;
            case 1: if ((i & 0x01900000) == 0x01000000) { int d = i >>> 12 & 15, x = i >>> 4 & 0xf000 | i & 0xfff; if ((i & 0x00600000) == 0) r[d] = x; else if ((i & 0x00600000) == 0x00400000) r[d] = r[d] & 0xffff | x << 16; else if ((i & 0x00600000) != 0x00200000) throw unknown(i, at); return; } data(i); return;
            case 2: single(i, (i & 1 << 23) != 0 ? i & 0xfff : -(i & 0xfff)); return;
            case 3: if ((i & 16) != 0) { media(i, at); return; } int o = shift(i, r[i & 15], i >>> 5 & 3, i >>> 7 & 31, true); single(i, (i & 1 << 23) != 0 ? o : -o); return;
            case 4: block(i); return;
            case 5: int to = at + 8 + (i << 8 >> 6); if ((i & 1 << 24) != 0) r[14] = at + 4; pc = to; return;
            case 6: if ((i >>> 9 & 7) == 5) { vmem(i, at); return; } throw unknown(i, at);
            default: if ((i & 1 << 24) == 0 && (i >>> 9 & 7) == 5) { if ((i & 16) == 0) vfp(i, at); else vmove(i, at); return; } throw unknown(i, at);
        }
    }

    private void data(int i) {
        boolean f = (i & 1 << 20) != 0; int a = r[i >>> 16 & 15], d = i >>> 12 & 15; if ((i & 1 << 25) == 0 && (i & 16) != 0 && (i >>> 16 & 15) == 15) a += 4; int b = operand(i), x;
        switch (i >>> 21 & 15) {
            case 0: x = a & b; break; case 1: x = a ^ b; break;
            case 2: x = add(a, ~b, 1, f); set(d, x); return; case 3: x = add(b, ~a, 1, f); set(d, x); return;
            case 4: x = add(a, b, 0, f); set(d, x); return; case 5: x = add(a, b, c ? 1 : 0, f); set(d, x); return;
            case 6: x = add(a, ~b, c ? 1 : 0, f); set(d, x); return; case 7: x = add(b, ~a, c ? 1 : 0, f); set(d, x); return;
            case 8: nz(a & b); c = carry; return; case 9: nz(a ^ b); c = carry; return; case 10: add(a, ~b, 1, true); return; case 11: add(a, b, 0, true); return;
            case 12: x = a | b; break; case 13: x = b; break; case 14: x = a & ~b; break; default: x = ~b;
        }
        if (f) { nz(x); c = carry; } set(d, x);
    }

    /** multiplications, half words, signed bytes, double words */
    private void extra(int i, int at) {
        int k = i >>> 5 & 3, d = i >>> 12 & 15, nn = i >>> 16 & 15, mm = i & 15;
        if (k == 0) {
            int s = r[i >>> 8 & 15], x = r[mm]; boolean f = (i & 1 << 20) != 0;
            switch (i >>> 21 & 15) {
                case 0: r[nn] = x * s; if (f) nz(r[nn]); return; case 1: r[nn] = x * s + r[d]; if (f) nz(r[nn]); return; case 3: r[nn] = r[d] - x * s; return;
                case 4: case 5: case 6: case 7: long q = (i & 1 << 22) != 0 ? (long) x * s : (x & 0xffffffffL) * (s & 0xffffffffL); if ((i & 1 << 21) != 0) q += r[d] & 0xffffffffL | (long) r[nn] << 32; r[d] = (int) q; r[nn] = (int) (q >>> 32); if (f) { n = q < 0; z = q == 0; } return;
                default: throw unknown(i, at);
            }
        }
        int o = (i & 1 << 22) != 0 ? i >>> 4 & 0xf0 | i & 15 : r[mm]; if ((i & 1 << 23) == 0) o = -o;
        int base = r[nn], a = (i & 1 << 24) != 0 ? base + o : base; boolean load = (i & 1 << 20) != 0;
        if (load) { int x = k == 1 ? h(a) : k == 2 ? m[a] : (short) h(a); if ((i & 1 << 24) == 0 || (i & 1 << 21) != 0) r[nn] = base + o; r[d] = x; return; }
        if (k == 1) h(a, r[d]); else if (k == 2) { int x = w(a), y = w(a + 4); if ((i & 1 << 24) == 0 || (i & 1 << 21) != 0) r[nn] = base + o; r[d] = x; r[d + 1] = y; return; } else { w(a, r[d]); w(a + 4, r[d + 1]); }
        if ((i & 1 << 24) == 0 || (i & 1 << 21) != 0) r[nn] = base + o;
    }

    private void misc(int i, int at) {
        switch (i & 0x0ff000f0) {
            case 0x01200010: jump(r[i & 15]); return; case 0x01200030: int to = r[i & 15]; r[14] = at + 4; jump(to); return;
            case 0x01600010: r[i >>> 12 & 15] = Integer.numberOfLeadingZeros(r[i & 15]); return;
            default:
                if ((i & 0x0f900090) == 0x01000080) {             // multiplications with half words
                    int x = r[i & 15], y = r[i >>> 8 & 15], d = i >>> 16 & 15, e = i >>> 12 & 15; y = (i & 64) != 0 ? y >> 16 : (short) y; int k = i >>> 21 & 3;
                    if (k == 1) { int q = (int) ((long) x * y >> 16); r[d] = (i & 32) != 0 ? q : q + r[e]; return; } x = (i & 32) != 0 ? x >> 16 : (short) x;
                    if (k == 2) { long q = (r[e] & 0xffffffffL | (long) r[d] << 32) + (long) x * y; r[e] = (int) q; r[d] = (int) (q >>> 32); } else r[d] = k == 0 ? x * y + r[e] : x * y; return;
                }
                throw unknown(i, at);
        }
    }

    private void single(int i, int o) {
        int nn = i >>> 16 & 15, d = i >>> 12 & 15, base = r[nn], a = (i & 1 << 24) != 0 ? base + o : base; boolean back = (i & 1 << 24) == 0 || (i & 1 << 21) != 0;
        if ((i & 1 << 20) != 0) { int x = (i & 1 << 22) != 0 ? m[a] & 255 : w(a); if (back) r[nn] = base + o; set(d, x); }
        else { int x = d == 15 ? r[15] : r[d]; if ((i & 1 << 22) != 0) m[a] = (byte) x; else w(a, x); if (back) r[nn] = base + o; }
    }

    private void block(int i) {
        int nn = i >>> 16 & 15, list = i & 0xffff, k = Integer.bitCount(list), base = r[nn], a; boolean up = (i & 1 << 23) != 0, before = (i & 1 << 24) != 0; a = up ? before ? base + 4 : base : before ? base - 4 * k : base - 4 * k + 4; int end = up ? base + 4 * k : base - 4 * k;
        if ((i & 1 << 20) != 0) { if ((i & 1 << 21) != 0) r[nn] = end; int to = 0; for (int j = 0; j < 16; j++) if ((list >>> j & 1) != 0) { int x = w(a); a += 4; if (j == 15) { to = x; } else r[j] = x; } if ((list & 0x8000) != 0) jump(to); }
        else { for (int j = 0; j < 16; j++) if ((list >>> j & 1) != 0) { w(a, r[j]); a += 4; } if ((i & 1 << 21) != 0) r[nn] = end; }
    }

    private void media(int i, int at) {
        int d = i >>> 12 & 15, nn = i >>> 16 & 15, x = r[i & 15], ro = Integer.rotateRight(x, i >>> 7 & 24);
        switch (i >>> 20 & 31) {
            case 0x0a: if ((i & 0xf0) == 0x70) { r[d] = (byte) ro + (nn == 15 ? 0 : r[nn]); return; } break;
            case 0x0b: if ((i & 0xf0) == 0x70) { r[d] = (short) ro + (nn == 15 ? 0 : r[nn]); return; } if ((i & 0xf0) == 0x30) { r[d] = Integer.reverseBytes(x); return; } if ((i & 0xf0) == 0xb0) { int y = Integer.reverseBytes(x); r[d] = y >>> 16 | y << 16; return; } break;
            case 0x0e: if ((i & 0xf0) == 0x70) { r[d] = (ro & 255) + (nn == 15 ? 0 : r[nn]); return; } break;
            case 0x0f: if ((i & 0xf0) == 0x70) { r[d] = (ro & 0xffff) + (nn == 15 ? 0 : r[nn]); return; } break;
            case 0x15: if ((i & 0xd0) == 0x10) { long q = (long) x * r[i >>> 8 & 15] + ((long) (d == 15 ? 0 : r[d]) << 32) + ((i & 32) != 0 ? 0x80000000L : 0); r[nn] = (int) (q >> 32); return; } break;      // smmul, smmla
            case 0x1a: case 0x1b: { int lo = i >>> 7 & 31, wd = (i >>> 16 & 31) + 1; r[d] = x << 32 - lo - wd >> 32 - wd; return; }
            case 0x1c: case 0x1d: { int lo = i >>> 7 & 31, hi = i >>> 16 & 31, mask = (-1 >>> 31 - (hi - lo)) << lo; r[d] = r[d] & ~mask | ((i & 15) == 15 ? 0 : x << lo & mask); return; }
            case 0x1e: case 0x1f: { int lo = i >>> 7 & 31, wd = (i >>> 16 & 31) + 1; r[d] = x << 32 - lo - wd >>> 32 - wd; return; }
            default:
        }
        throw unknown(i, at);
    }
    private void special(int i, int at) { if ((i & 0x0d70f000) == 0x0550f000 || (i & 0x0ff00000) == 0x05700000) return; throw unknown(i, at); }      // hints to the memory, barriers

    // ---- numbers with a point
    private static int sd(int i) { return i >>> 11 & 30 | i >>> 22 & 1; }
    private static int sn(int i) { return i >>> 15 & 30 | i >>> 7 & 1; }
    private static int sm(int i) { return i << 1 & 30 | i >>> 5 & 1; }
    private static int dd(int i) { return i >>> 12 & 15 | i >>> 18 & 16; }
    private static int dn(int i) { return i >>> 16 & 15 | i >>> 3 & 16; }
    private static int dm(int i) { return i & 15 | i >>> 1 & 16; }

    private void vmem(int i, int at) {
        boolean dbl = (i & 256) != 0, load = (i & 1 << 20) != 0, up = (i & 1 << 23) != 0, pre = (i & 1 << 24) != 0, back = (i & 1 << 21) != 0; int nn = i >>> 16 & 15, im = i & 255;
        if (!pre && !up && !back) {                            // two registers at once
            int a = r[i >>> 12 & 15], b = r[i >>> 16 & 15], k = dbl ? 2 * dm(i) : sm(i); if (load) { r[i >>> 12 & 15] = s[k]; r[i >>> 16 & 15] = s[k + 1]; } else { s[k] = a; s[k + 1] = b; } return;
        }
        int k = dbl ? 2 * dd(i) : sd(i), base = r[nn];
        if (pre && !back) { int a = up ? base + 4 * im : base - 4 * im; if (load) { s[k] = w(a); if (dbl) s[k + 1] = w(a + 4); } else { w(a, s[k]); if (dbl) w(a + 4, s[k + 1]); } return; }
        int a = up ? base : base - 4 * im, cnt = dbl ? im & ~1 : im; for (int j = 0; j < cnt; j++) if (load) s[k + j] = w(a + 4 * j); else w(a + 4 * j, s[k + j]);
        if (back) r[nn] = up ? base + 4 * im : base - 4 * im;
    }

    private void vmove(int i, int at) {
        int t = i >>> 12 & 15; boolean load = (i & 1 << 20) != 0;
        if ((i & 256) == 0) {
            int op = i >>> 21 & 7; if (op == 0) { int k = sn(i); if (load) r[t] = s[k]; else s[k] = r[t]; return; }
            if (op == 7) { if (!load) return; int x = (fn ? 8 : 0) | (fz ? 4 : 0) | (fc ? 2 : 0) | (fv ? 1 : 0); if (t == 15) { n = fn; z = fz; c = fc; v = fv; } else r[t] = x << 28; return; }
        } else if ((i >>> 23 & 1) == 0 && (i >>> 5 & 3) == 0 && (i >>> 22 & 1) == 0) { int k = 2 * dn(i) + (i >>> 21 & 1); if (load) r[t] = s[k]; else s[k] = r[t]; return; }
        throw unknown(i, at);
    }

    private void compare(double a, double b) { if (a != a || b != b) { fn = fz = false; fc = fv = true; } else { fn = a < b; fz = a == b; fc = a >= b; fv = false; } }
    private static int unsigned(double x) { return x <= 0 || x != x ? 0 : x >= 4294967295.0 ? -1 : (int) (long) x; }

    private void vfp(int i, int at) {
        boolean dbl = (i & 256) != 0, op = (i & 64) != 0;
        switch (i >>> 20 & 11) {                               // without bit 22, which belongs to the register
            case 0: if (dbl) { double x = d(dn(i)) * d(dm(i)); d(dd(i), d(dd(i)) + (op ? -x : x)); } else { float x = f(sn(i)) * f(sm(i)); f(sd(i), f(sd(i)) + (op ? -x : x)); } return;
            case 1: if (dbl) { double x = d(dn(i)) * d(dm(i)); d(dd(i), -d(dd(i)) + (op ? -x : x)); } else { float x = f(sn(i)) * f(sm(i)); f(sd(i), -f(sd(i)) + (op ? -x : x)); } return;
            case 2: if (dbl) { double x = d(dn(i)) * d(dm(i)); d(dd(i), op ? -x : x); } else { float x = f(sn(i)) * f(sm(i)); f(sd(i), op ? -x : x); } return;
            case 3: if (dbl) { double x = d(dm(i)); d(dd(i), d(dn(i)) + (op ? -x : x)); } else { float x = f(sm(i)); f(sd(i), f(sn(i)) + (op ? -x : x)); } return;
            case 8: if (op) break; if (dbl) d(dd(i), d(dn(i)) / d(dm(i))); else f(sd(i), f(sn(i)) / f(sm(i))); return;
            case 11: break;
            default: throw unknown(i, at);
        }
        if (!op) {                                             // a number in the instruction itself
            int im = i >>> 12 & 0xf0 | i & 15, e = im >>> 6 & 1; if (dbl) { long q = (long) (im >>> 7) << 63 | (e == 0 ? 0x4000000000000000L : 0x3fc0000000000000L) | (long) (im & 63) << 48; s[2 * dd(i)] = (int) q; s[2 * dd(i) + 1] = (int) (q >>> 32); } else s[sd(i)] = im >>> 7 << 31 | (e == 0 ? 0x40000000 : 0x3e000000) | (im & 63) << 19; return;
        }
        boolean top = (i & 128) != 0;
        switch (i >>> 16 & 15) {
            case 0: if (dbl) d(dd(i), top ? Math.abs(d(dm(i))) : d(dm(i))); else f(sd(i), top ? Math.abs(f(sm(i))) : f(sm(i))); return;
            case 1: if (dbl) d(dd(i), top ? Math.sqrt(d(dm(i))) : -d(dm(i))); else f(sd(i), top ? (float) Math.sqrt(f(sm(i))) : -f(sm(i))); return;
            case 4: if (dbl) compare(d(dd(i)), d(dm(i))); else compare(f(sd(i)), f(sm(i))); return;
            case 5: if (dbl) compare(d(dd(i)), 0); else compare(f(sd(i)), 0); return;
            case 7: if (!top) break; if (dbl) f(sd(i), (float) d(dm(i))); else d(dd(i), f(sm(i))); return;
            case 8: { int x = s[sm(i)]; double y = top ? x : x & 0xffffffffL; if (dbl) d(dd(i), y); else f(sd(i), top ? (float) x : (float) (x & 0xffffffffL)); return; }
            case 12: case 13: { double x = dbl ? d(dm(i)) : f(sm(i)); if (!top) x = Math.rint(x); s[sd(i)] = (i & 1 << 16) != 0 ? (int) x : unsigned(x); return; }
            default:
        }
        throw unknown(i, at);
    }
}
