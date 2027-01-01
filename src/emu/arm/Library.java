package emu.arm;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** An ARM library (ELF) in a memory of its own, linked with functions written in Java. */
public final class Library {
    private static final int STACK = 1 << 20;
    public final byte[] memory;
    public final Map<String, Integer> symbols = new HashMap<>();
    private final TreeMap<Integer, String> places = new TreeMap<>();
    private final Arm.Host[] host = new Arm.Host[4096];
    private final Map<String, Integer> hostAt = new HashMap<>();
    private final Map<String, Arm.Host> functions;
    private final Map<String, Integer> data;
    private final int base;
    private int hosts, heap, end, stacks, codeEnd; private Translator translator; private final TreeMap<Integer, Integer> sizes = new TreeMap<>();
    private final TreeMap<Integer, List<Integer>> free = new TreeMap<>();
    public final List<String> missing = new ArrayList<>();

    /** @param functions what the library asks the system for, and functions of its own that are to be replaced
     *  @param translate whether its code is turned into Java, which is much faster */
    public Library(byte[] file, int size, Map<String, Arm.Host> functions, Libc libc, boolean translate) {
        memory = new byte[size]; this.functions = functions; base = 0x400000; stacks = size - 64; ByteBuffer b = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        int ph = b.getInt(28), n = b.getShort(44), dyn = 0;
        for (int i = 0; i < n; i++) { int p = ph + 32 * i, type = b.getInt(p), v = b.getInt(p + 8); if (type == 1) { if ((b.getInt(p + 24) & 1) != 0) codeEnd = base + v + b.getInt(p + 16); System.arraycopy(file, b.getInt(p + 4), memory, base + v, b.getInt(p + 16)); end = Math.max(end, base + v + b.getInt(p + 20)); } if (type == 2) dyn = base + v; }
        heap = end + 0xffff & ~0xffff; libc.use(this); data = libc.data(); Arm a = cpu(); Map<Integer, Integer> d = new HashMap<>(); for (int p = dyn; a.w(p) != 0; p += 8) d.putIfAbsent(a.w(p), a.w(p + 4));
        int str = base + d.get(5), sym = base + d.get(6), count = a.w(base + d.get(4) + 4);
        for (int i = 1; i < count; i++) { int p = sym + 16 * i; if (a.h(p + 14) != 0) { String s = text(str + a.w(p)); int v = base + a.w(p + 4); symbols.put(s, v); if ((a.b(p + 12) & 15) == 2) { places.put(v, s); if (a.w(p + 8) > 0) sizes.put(v, a.w(p + 8)); } } }
        link(a, d.get(17), d.get(18), str, sym); link(a, d.get(23), d.get(2), str, sym); if (translate) translator = new Translator(memory, base, codeEnd, sizes);
    }

    private void link(Arm a, Integer at, Integer size, int str, int sym) {
        if (at == null || size == null) return;
        for (int p = base + at; p < base + at + size; p += 8) {
            int where = base + a.w(p), info = a.w(p + 4), type = info & 255, s = sym + 16 * (info >>> 8);
            switch (type) {
                case 23 -> a.w(where, base + a.w(where));
                case 2, 21, 22 -> { String name = text(str + a.w(s)); int v = find(name, a.h(s + 14) != 0); a.w(where, type == 2 ? a.w(where) + v : v); }
                default -> throw new IllegalArgumentException("relocation " + type);
            }
        }
    }

    private int find(String name, boolean own) {
        if (functions.containsKey(name)) return hostAt.computeIfAbsent(name, k -> add(functions.get(k)));
        if (own) return symbols.get(name); if (data.containsKey(name)) return data.get(name);
        missing.add(name); return hostAt.computeIfAbsent(name, k -> add(a -> { throw new UnsupportedOperationException("the library asks for " + k + ", called from " + where(a.r[14])); }));
    }
    /** an address that the library can call and that leads to a function in Java */
    public synchronized int add(Arm.Host h) { host[hosts] = h; return Arm.HOST + 4 * hosts++; }

    /** a further thread with a stack of its own */
    public synchronized Arm cpu() { Arm a = new Arm(memory, host, translator, base, codeEnd); a.r[13] = stacks; stacks -= STACK; return a; }

    public String text(int a) { int e = a; while (memory[e] != 0) e++; return new String(memory, a, e - a, StandardCharsets.ISO_8859_1); }
    public int put(String s) { byte[] b = s.getBytes(StandardCharsets.UTF_8); int a = alloc(b.length + 1); System.arraycopy(b, 0, memory, a, b.length); memory[a + b.length] = 0; return a; }
    /** the name of the function around an address, for messages */
    public String where(int a) { var e = places.floorEntry(a); return e == null ? Integer.toHexString(a) : e.getValue() + "+" + Integer.toHexString(a - e.getKey()); }

    // ---- the heap: blocks of 2^n and 1.5 * 2^n bytes, with their size in front
    private static int room(int n) { int x = 16; while (x < n) { if (x + x / 2 >= n && x >= 32) return x + x / 2; x *= 2; } return x; }
    public synchronized int alloc(int n) {
        if (n < 0) return 0; int size = room(n + 8); List<Integer> l = free.get(size); if (l != null && !l.isEmpty()) return l.remove(l.size() - 1);
        int a = heap; if (a + size > stacks - STACK) return 0; heap += size; ByteBuffer.wrap(memory).order(ByteOrder.LITTLE_ENDIAN).putInt(a, size); return a + 8;
    }
    public synchronized void free(int a) { if (a != 0) free.computeIfAbsent(size(a) + 8, k -> new ArrayList<>()).add(a); }
    public int size(int a) { return ByteBuffer.wrap(memory).order(ByteOrder.LITTLE_ENDIAN).getInt(a - 8) - 8; }
    public int realloc(int a, int n) { if (a == 0) return alloc(n); int old = size(a); if (n <= old) return a; int b = alloc(n); if (b != 0) { System.arraycopy(memory, a, memory, b, old); free(a); } return b; }
    public void clear(int a, int n) { Arrays.fill(memory, a, a + n, (byte) 0); }
    public int used() { return heap; }
}
