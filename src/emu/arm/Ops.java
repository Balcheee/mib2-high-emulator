package emu.arm;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;

/** Small steps that translated code is made of. */
public final class Ops {
    private static final VarHandle I = MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.LITTLE_ENDIAN), S = MethodHandles.byteArrayViewVarHandle(short[].class, ByteOrder.LITTLE_ENDIAN);
    public static int w(byte[] m, int a) { return (int) I.get(m, a); }
    public static void w(byte[] m, int a, int x) { I.set(m, a, x); }
    public static int h(byte[] m, int a) { return (short) S.get(m, a) & 0xffff; }
    public static int sh(byte[] m, int a) { return (short) S.get(m, a); }
    public static void h(byte[] m, int a, int x) { S.set(m, a, (short) x); }
    public static int b(byte[] m, int a) { return m[a] & 255; }
    public static int sb(byte[] m, int a) { return m[a]; }
    public static void b(byte[] m, int a, int x) { m[a] = (byte) x; }
    public static int n(int x) { return x >>> 31; }
    public static int z(int x) { return x == 0 ? 1 : 0; }
    public static int subC(int a, int b) { return Integer.compareUnsigned(a, b) >= 0 ? 1 : 0; }
    public static int subV(int a, int b) { return ((a ^ b) & (a ^ a - b)) >>> 31; }
    public static int addC(int a, int b) { return Integer.compareUnsigned(a + b, a) < 0 ? 1 : 0; }
    public static int addV(int a, int b) { return (~(a ^ b) & (a ^ a + b)) >>> 31; }
    private static float f(int x) { return Float.intBitsToFloat(x); }
    private static int i(float x) { return Float.floatToRawIntBits(x); }
    public static void mul(int[] s, int d, int n, int m) { s[d] = i(f(s[n]) * f(s[m])); }
    public static void add(int[] s, int d, int n, int m) { s[d] = i(f(s[n]) + f(s[m])); }
    public static void sub(int[] s, int d, int n, int m) { s[d] = i(f(s[n]) - f(s[m])); }
    public static void div(int[] s, int d, int n, int m) { s[d] = i(f(s[n]) / f(s[m])); }
    public static void mla(int[] s, int d, int n, int m) { s[d] = i(f(s[d]) + f(s[n]) * f(s[m])); }
    public static void mls(int[] s, int d, int n, int m) { s[d] = i(f(s[d]) - f(s[n]) * f(s[m])); }
}
