package emu.arm;

import static jdk.internal.org.objectweb.asm.Opcodes.*;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.TreeSet;
import jdk.internal.org.objectweb.asm.ClassWriter;
import jdk.internal.org.objectweb.asm.Label;
import jdk.internal.org.objectweb.asm.MethodVisitor;

/**
 * Turns functions of the library into Java classes, each one when it is called for the first time. Java then makes
 * machine code of them. What is not translated here is done by the interpreter (Arm.step), so the result is the same.
 *
 * A translated function returns the address at which it goes on: the one after its call, or the function it calls next.
 */
final class Translator extends ClassLoader {
    private static final String ARM = "emu/arm/Arm", OPS = "emu/arm/Ops", GO = "(L" + ARM + ";I)I";
    /** marks places that were looked at and have no translation */
    static final Code NONE = (a, pc) -> { throw new IllegalStateException(); };
    private final byte[] m;
    private final int low;
    private final NavigableMap<Integer, Integer> functions;
    /** the code for every place at which a function may be entered */
    final Code[] table;
    private final java.util.Set<Integer> tooLarge = new java.util.HashSet<>();
    private MethodVisitor v;
    private int i, at;

    /** @param functions address and size of every function */
    Translator(byte[] memory, int low, int high, NavigableMap<Integer, Integer> functions) { super(Translator.class.getClassLoader()); m = memory; this.low = low; this.functions = functions; table = new Code[high - low + 3 >> 2]; }

    /** the translation that can be entered at this address, or NONE */
    synchronized Code find(int pc) {
        int k = pc - low >> 2; if (table[k] != null) return table[k]; if (!known(pc)) return table[k] = NONE; var f = functions.floorEntry(pc);
        try { Code c = (Code) Class.forName(name(f.getKey()), true, this).getDeclaredConstructor().newInstance(); if (!tooLarge.contains(f.getKey())) for (int e : entries(f.getKey(), f.getKey() + f.getValue())) if (table[e - low >> 2] == null) table[e - low >> 2] = c; if (table[k] == null) table[k] = NONE; return table[k]; }
        catch (ReflectiveOperationException | LinkageError e) { throw new IllegalStateException("translating " + Integer.toHexString(pc), e); }
    }
    /** Some functions have no name in the library. What is called and lies between two others is one of them. */
    private boolean known(int pc) {
        if (pc < low || pc - low >> 2 >= table.length) return false; var f = functions.floorEntry(pc); if (f != null && pc < f.getKey() + f.getValue()) return true;
        var next = functions.higherKey(pc); functions.put(pc, (next == null ? low + 4 * table.length : next) - pc); return true;
    }
    private static String name(int f) { return "emu.arm.F" + Integer.toHexString(f); }
    @Override protected Class<?> findClass(String n) throws ClassNotFoundException { if (!n.startsWith("emu.arm.F")) throw new ClassNotFoundException(n); int f = Integer.parseInt(n.substring(9), 16); Integer size = functions.get(f); if (size == null) throw new ClassNotFoundException(n); byte[] b; try { b = translate(f, f + size); } catch (jdk.internal.org.objectweb.asm.MethodTooLargeException e) { tooLarge.add(f); b = left(f); } return defineClass(n, b, 0, b.length); }

    // ---- what belongs to a function: everything that can be reached from its beginning
    private static boolean always(int i) { return i >>> 28 == 14; }
    private static boolean branch(int i) { return (i >>> 25 & 7) == 5; }
    private static boolean writesPc(int i) {
        int k = i >>> 25 & 7; boolean bx = (i & 0x0ffffff0) == 0x012fff10; if (bx) return true; if (k == 4) return (i & 1 << 20) != 0 && (i & 0x8000) != 0; if ((i >>> 12 & 15) != 15) return false;
        if (k == 2 || k == 3 && (i & 16) == 0) return (i & 1 << 20) != 0; if (k <= 1) return !((i & 0x90) == 0x90 && k == 0) && (i & 0x01900000) != 0x01000000 && (i >>> 23 & 3) != 2; return false;
    }
    private static boolean callsRegister(int i) { return (i & 0x0ffffff0) == 0x012fff30; }
    private TreeSet<Integer> reached(int from, int to) {
        TreeSet<Integer> s = new TreeSet<>(); Deque<Integer> todo = new ArrayDeque<>(); todo.add(from);
        while (!todo.isEmpty()) {
            int p = todo.pop(); if (p < from || p >= to || !s.add(p)) continue; int i = Ops.w(m, p); if (i >>> 28 == 15) { todo.add(p + 4); continue; }
            if (branch(i)) { if ((i & 1 << 24) != 0) todo.add(p + 4); else { todo.add(p + 8 + (i << 8 >> 6)); if (!always(i)) todo.add(p + 4); } }
            else { if (!writesPc(i) || !always(i)) todo.add(p + 4); if ((i & 0x0ffff070) == 0x008ff000 || (i & 0x0ffff070) == 0x079ff000 && false) { int q = p + 8; while (q < to && branch(Ops.w(m, q)) && always(Ops.w(m, q))) { todo.add(q); q += 4; } } }      // add pc, pc, r, lsl #2 with a row of branches behind it
        }
        return s;
    }
    /** where it may be entered: at the beginning, after a call, and behind anything that the interpreter has to do */
    private TreeSet<Integer> entries(int from, int to) { TreeSet<Integer> r = reached(from, to), e = new TreeSet<>(); e.add(from); for (int p : r) { int i = Ops.w(m, p); if (i >>> 28 != 15 && branch(i) && (i & 1 << 24) != 0 || callsRegister(i)) { if (r.contains(p + 4)) e.add(p + 4); } if ((i & 0x0ffff070) == 0x008ff000) for (int q = p + 8; r.contains(q) && branch(Ops.w(m, q)) && always(Ops.w(m, q)); q += 4) e.add(q); } return e; }

    private byte[] translate(int from, int to) {
        TreeSet<Integer> all = reached(from, to), in = entries(from, to); String n = name(from).replace('.', '/'); ClassWriter c = new ClassWriter(ClassWriter.COMPUTE_MAXS); c.visit(V1_6, ACC_PUBLIC | ACC_FINAL | ACC_SUPER, n, null, "java/lang/Object", new String[]{"emu/arm/Code"});
        MethodVisitor q = c.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null); q.visitCode(); q.visitVarInsn(ALOAD, 0); q.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false); q.visitInsn(RETURN); q.visitMaxs(0, 0); q.visitEnd();
        q = c.visitMethod(ACC_PUBLIC, "go", GO, null, null); q.visitCode(); q.visitVarInsn(ALOAD, 1); q.visitVarInsn(ILOAD, 2); q.visitMethodInsn(INVOKESTATIC, n, "f", GO, false); q.visitInsn(IRETURN); q.visitMaxs(0, 0); q.visitEnd();
        v = c.visitMethod(ACC_PUBLIC | ACC_STATIC, "f", GO, null, null); v.visitCode(); Label[] l = new Label[to - from >> 2]; for (int p : all) l[p - from >> 2] = new Label(); Label lost = new Label();
        v.visitVarInsn(ALOAD, 0); v.visitFieldInsn(GETFIELD, ARM, "r", "[I"); v.visitVarInsn(ASTORE, 2); v.visitVarInsn(ALOAD, 0); v.visitFieldInsn(GETFIELD, ARM, "s", "[I"); v.visitVarInsn(ASTORE, 3); v.visitVarInsn(ALOAD, 0); v.visitFieldInsn(GETFIELD, ARM, "m", "[B"); v.visitVarInsn(ASTORE, 4); for (int k = 5; k <= 11; k++) { v.visitInsn(ICONST_0); v.visitVarInsn(ISTORE, k); }
        int[] keys = in.stream().mapToInt(Integer::intValue).toArray(); if (keys.length > 1) { Label[] go = Arrays.stream(keys).mapToObj(k -> l[k - from >> 2]).toArray(Label[]::new); v.visitVarInsn(ILOAD, 1); v.visitLookupSwitchInsn(lost, keys, go); } else { v.visitVarInsn(ILOAD, 1); push(from); v.visitJumpInsn(IF_ICMPEQ, l[0]); v.visitJumpInsn(GOTO, lost); }
        for (int p : all) {
            at = p; i = Ops.w(m, p); v.visitLabel(l[p - from >> 2]); Label next = new Label(); int cond = i >>> 28; if (cond == 15) { if (!all.contains(p + 4)) leave(p + 4); else if (all.higher(p) != p + 4) v.visitJumpInsn(GOTO, l[p + 4 - from >> 2]); continue; } if (cond != 14) unless(cond, next);
            if (branch(i)) { int goal = p + 8 + (i << 8 >> 6); if ((i & 1 << 24) != 0) call(goal, p + 4, next); else if (goal >= from && goal < to && l[goal - from >> 2] != null) v.visitJumpInsn(GOTO, l[goal - from >> 2]); else tail(goal); }
            else if ((i & 0x0ffffff0) == 0x012fff10) { r(i & 15); v.visitInsn(IRETURN); }
            else if (callsRegister(i)) { r(i & 15); v.visitVarInsn(ISTORE, 9); set(14, () -> push(at + 4)); v.visitVarInsn(ALOAD, 0); v.visitVarInsn(ILOAD, 9); push(at + 4); v.visitMethodInsn(INVOKEVIRTUAL, ARM, "through", "(II)I", false); back(p + 4, next); }
            else if (writesPc(i)) jump();
            else one();
            v.visitLabel(next); int follows = p + 4; if (!always(i) || !branch(i) && !writesPc(i) || (i & 1 << 24) != 0 && branch(i) || callsRegister(i)) { if (!all.contains(follows)) leave(follows); else if (!Integer.valueOf(follows).equals(all.higher(p))) v.visitJumpInsn(GOTO, l[follows - from >> 2]); }
        }
        v.visitLabel(lost); v.visitVarInsn(ALOAD, 0); v.visitVarInsn(ILOAD, 1); v.visitMethodInsn(INVOKEVIRTUAL, ARM, "lost", "(I)I", false); v.visitInsn(IRETURN); v.visitMaxs(0, 0); v.visitEnd(); c.visitEnd(); return c.toByteArray();
    }

    /** a function that is too long for one Java method: the interpreter does it */
    private byte[] left(int f) {
        String n = name(f).replace('.', '/'); ClassWriter c = new ClassWriter(ClassWriter.COMPUTE_MAXS); c.visit(V1_6, ACC_PUBLIC | ACC_FINAL | ACC_SUPER, n, null, "java/lang/Object", new String[]{"emu/arm/Code"});
        MethodVisitor q = c.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null); q.visitCode(); q.visitVarInsn(ALOAD, 0); q.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false); q.visitInsn(RETURN); q.visitMaxs(0, 0); q.visitEnd();
        q = c.visitMethod(ACC_PUBLIC, "go", GO, null, null); q.visitCode(); q.visitVarInsn(ILOAD, 2); q.visitInsn(IRETURN); q.visitMaxs(0, 0); q.visitEnd(); q = c.visitMethod(ACC_PUBLIC | ACC_STATIC, "f", GO, null, null); q.visitCode(); q.visitVarInsn(ILOAD, 1); q.visitInsn(IRETURN); q.visitMaxs(0, 0); q.visitEnd(); c.visitEnd(); return c.toByteArray();
    }

    // ---- the parts of the Java code. Places: 0 processor, 1 address, 2 r, 3 s, 4 memory, 5 to 8 the flags n z c v, 9 to 11 for computing
    private void push(int x) { if (x >= -1 && x <= 5) v.visitInsn(ICONST_0 + x); else if (x >= -128 && x < 128) v.visitIntInsn(BIPUSH, x); else if (x >= -32768 && x < 32768) v.visitIntInsn(SIPUSH, x); else v.visitLdcInsn(x); }
    private void r(int k) { if (k == 15) { push(at + 8); return; } v.visitVarInsn(ALOAD, 2); push(k); v.visitInsn(IALOAD); }
    private void set(int k, Runnable x) { v.visitVarInsn(ALOAD, 2); push(k); x.run(); v.visitInsn(IASTORE); }
    private void op(String n, String d) { v.visitMethodInsn(INVOKESTATIC, OPS, n, d, false); }
    private void leave(int to) { push(to); v.visitInsn(IRETURN); }
    private void tail(int goal) { if (known(goal) && functions.containsKey(goal)) { v.visitVarInsn(ALOAD, 0); push(goal); v.visitMethodInsn(INVOKESTATIC, name(goal).replace('.', '/'), "f", GO, false); v.visitInsn(IRETURN); } else leave(goal); }
    /** after a call: go on here if it came back here, otherwise leave it to the caller */
    private void back(int expected, Label next) { v.visitInsn(DUP); push(expected); Label here = new Label(); v.visitJumpInsn(IF_ICMPEQ, here); v.visitInsn(IRETURN); v.visitLabel(here); v.visitInsn(POP); v.visitJumpInsn(GOTO, next); }
    private void call(int goal, int after, Label next) {
        set(14, () -> push(after)); int real = through(goal);
        if (known(real) && functions.containsKey(real)) { v.visitVarInsn(ALOAD, 0); push(real); v.visitMethodInsn(INVOKESTATIC, name(real).replace('.', '/'), "f", GO, false); }
        else { v.visitVarInsn(ALOAD, 0); push(real); push(after); v.visitMethodInsn(INVOKEVIRTUAL, ARM, "through", "(II)I", false); } back(after, next);
    }
    /** calls between functions go through a small piece of code that reads the address from a table; the table does not change */
    private int through(int goal) {
        int a = Ops.w(m, goal), b = Ops.w(m, goal + 4), c = Ops.w(m, goal + 8); if ((a & 0xfffff000) != 0xe28fc000 || (b & 0xfffff000) != 0xe28cc000 || (c & 0xfffff000) != 0xe5bcf000) return goal;
        return Ops.w(m, goal + 8 + Integer.rotateRight(a & 255, a >>> 7 & 30) + Integer.rotateRight(b & 255, b >>> 7 & 30) + (c & 0xfff));
    }
    private void flag(int k) { v.visitVarInsn(ILOAD, 5 + k); }
    private void unless(int cond, Label to) {
        switch (cond) {
            case 0: flag(1); v.visitJumpInsn(IFEQ, to); return; case 1: flag(1); v.visitJumpInsn(IFNE, to); return; case 2: flag(2); v.visitJumpInsn(IFEQ, to); return; case 3: flag(2); v.visitJumpInsn(IFNE, to); return; case 4: flag(0); v.visitJumpInsn(IFEQ, to); return; case 5: flag(0); v.visitJumpInsn(IFNE, to); return; case 6: flag(3); v.visitJumpInsn(IFEQ, to); return; case 7: flag(3); v.visitJumpInsn(IFNE, to); return;
            case 8: flag(2); v.visitJumpInsn(IFEQ, to); flag(1); v.visitJumpInsn(IFNE, to); return; case 9: { Label yes = new Label(); flag(2); v.visitJumpInsn(IFEQ, yes); flag(1); v.visitJumpInsn(IFEQ, to); v.visitLabel(yes); return; }
            case 10: flag(0); flag(3); v.visitJumpInsn(IF_ICMPNE, to); return; case 11: flag(0); flag(3); v.visitJumpInsn(IF_ICMPEQ, to); return; case 12: flag(1); v.visitJumpInsn(IFNE, to); flag(0); flag(3); v.visitJumpInsn(IF_ICMPNE, to); return;
            default: { Label yes = new Label(); flag(1); v.visitJumpInsn(IFNE, yes); flag(0); flag(3); v.visitJumpInsn(IF_ICMPEQ, to); v.visitLabel(yes); }
        }
    }
    private void flagsOut() { String[] f = {"n", "z", "c", "v"}; for (int k = 0; k < 4; k++) { v.visitVarInsn(ALOAD, 0); flag(k); v.visitFieldInsn(PUTFIELD, ARM, f[k], "Z"); } }
    private void flagsIn() { String[] f = {"n", "z", "c", "v"}; for (int k = 0; k < 4; k++) { v.visitVarInsn(ALOAD, 0); v.visitFieldInsn(GETFIELD, ARM, f[k], "Z"); v.visitVarInsn(ISTORE, 5 + k); } }
    /** The condition was checked already, so the interpreter gets the instruction as one that is always done. */
    private void interpret() { v.visitVarInsn(ALOAD, 0); push(i & 0x0fffffff | 0xe0000000); push(at); v.visitMethodInsn(INVOKEVIRTUAL, ARM, "one", "(II)V", false); }
    /** the interpreter does this instruction */
    private void ask() { flagsOut(); interpret(); flagsIn(); }
    private void jump() {
        int k = i >>> 25 & 7;
        if (k == 4) { int list = i & 0x7fff; int nn = i >>> 16 & 15; if ((i & 1 << 23) != 0 && (i & 1 << 24) == 0 && nn == 13 && (i & 1 << 21) != 0) { load(list, nn); r13(4 * Integer.bitCount(list)); v.visitInsn(IRETURN); return; } }      // pop {..., pc}
        flagsOut(); interpret(); v.visitVarInsn(ALOAD, 0); v.visitFieldInsn(GETFIELD, ARM, "pc", "I"); v.visitInsn(IRETURN);
    }
    private void r13(int o) { v.visitVarInsn(ALOAD, 4); v.visitVarInsn(ILOAD, 9); push(o); v.visitInsn(IADD); op("w", "([BI)I"); set(13, () -> { v.visitVarInsn(ILOAD, 9); push(o + 4); v.visitInsn(IADD); }); }
    private void load(int list, int nn) { r(nn); v.visitVarInsn(ISTORE, 9); int o = 0; for (int j = 0; j < 15; j++) if ((list >>> j & 1) != 0) { int off = o; set(j, () -> { v.visitVarInsn(ALOAD, 4); v.visitVarInsn(ILOAD, 9); push(off); v.visitInsn(IADD); op("w", "([BI)I"); }); o += 4; } }

    /** the second operand, if it can be had without touching the carry flag */
    private boolean plain() { if ((i & 1 << 25) != 0) return true; return (i & 16) == 0 && !((i & 0xfe0) != 0 && (i >>> 7 & 31) == 0); }
    private void operand() {
        if ((i & 1 << 25) != 0) { push(Integer.rotateRight(i & 255, i >>> 7 & 30)); return; } r(i & 15); int by = i >>> 7 & 31; if (by == 0) return; push(by); switch (i >>> 5 & 3) { case 0 -> v.visitInsn(ISHL); case 1 -> v.visitInsn(IUSHR); case 2 -> v.visitInsn(ISHR); default -> v.visitMethodInsn(INVOKESTATIC, "java/lang/Integer", "rotateRight", "(II)I", false); }
    }
    private void nz(int place) { v.visitVarInsn(ILOAD, place); op("n", "(I)I"); v.visitVarInsn(ISTORE, 5); v.visitVarInsn(ILOAD, place); op("z", "(I)I"); v.visitVarInsn(ISTORE, 6); }

    private void one() {
        switch (i >>> 25 & 7) {
            case 0: if ((i & 0x90) == 0x90) { extra(); return; } if ((i & 0x01900000) == 0x01000000) { ask(); return; } data(); return;
            case 1: if ((i & 0x01900000) == 0x01000000) { int d = i >>> 12 & 15, x = i >>> 4 & 0xf000 | i & 0xfff; if ((i & 0x00600000) == 0) set(d, () -> push(x)); else if ((i & 0x00600000) == 0x00400000) set(d, () -> { r(d); push(0xffff); v.visitInsn(IAND); push(x << 16); v.visitInsn(IOR); }); else if ((i & 0x00600000) != 0x00200000) ask(); return; } data(); return;
            case 2: single(() -> push(i & 0xfff)); return;
            case 3: if ((i & 16) != 0) { media(); return; } if ((i >>> 7 & 31) == 0 && (i >>> 5 & 3) != 0) { ask(); return; } { int keep = i; single(() -> { i &= ~(1 << 25); operand(); i = keep; }); } return;
            case 4: block(); return;
            case 6: case 7: numbers(); return;
            default: ask();
        }
    }
    private void data() {
        boolean f = (i & 1 << 20) != 0; int o = i >>> 21 & 15, d = i >>> 12 & 15, n = i >>> 16 & 15; boolean logic = o < 2 || o == 8 || o == 9 || o >= 12;
        if (!plain() || o >= 5 && o <= 7 || f && logic && !(((i & 1 << 25) != 0 ? (i >>> 8 & 15) == 0 : (i & 0xff0) == 0))) { ask(); return; }
        if (!f) { set(d, () -> compute(o, n)); return; }
        if (logic) { compute(o, n); v.visitVarInsn(ISTORE, 11); nz(11); if (o != 8 && o != 9) set(d, () -> v.visitVarInsn(ILOAD, 11)); return; }
        r(n); v.visitVarInsn(ISTORE, 9); operand(); v.visitVarInsn(ISTORE, 10); boolean sub = o == 2 || o == 10, rev = o == 3; int x = rev ? 10 : 9, y = rev ? 9 : 10; v.visitVarInsn(ILOAD, x); v.visitVarInsn(ILOAD, y); v.visitInsn(sub || rev ? ISUB : IADD); v.visitVarInsn(ISTORE, 11); nz(11);
        v.visitVarInsn(ILOAD, x); v.visitVarInsn(ILOAD, y); op(sub || rev ? "subC" : "addC", "(II)I"); v.visitVarInsn(ISTORE, 7); v.visitVarInsn(ILOAD, x); v.visitVarInsn(ILOAD, y); op(sub || rev ? "subV" : "addV", "(II)I"); v.visitVarInsn(ISTORE, 8); if (o < 8) set(d, () -> v.visitVarInsn(ILOAD, 11));
    }
    private void compute(int o, int n) {
        if (o == 13) { operand(); return; } if (o == 15) { operand(); push(-1); v.visitInsn(IXOR); return; } if (o == 3) { operand(); r(n); v.visitInsn(ISUB); return; } r(n); operand();
        switch (o) { case 0, 8 -> v.visitInsn(IAND); case 1, 9 -> v.visitInsn(IXOR); case 2 -> v.visitInsn(ISUB); case 4 -> v.visitInsn(IADD); case 12 -> v.visitInsn(IOR); default -> { push(-1); v.visitInsn(IXOR); v.visitInsn(IAND); } }
    }
    /** puts the address into place 9 and, if wanted, the changed base register into place 10 */
    private void address(Runnable o) { int n = i >>> 16 & 15; boolean up = (i & 1 << 23) != 0, pre = (i & 1 << 24) != 0; r(n); o.run(); v.visitInsn(up ? IADD : ISUB); v.visitVarInsn(ISTORE, 10); if (pre) v.visitVarInsn(ILOAD, 10); else r(n); v.visitVarInsn(ISTORE, 9); }
    private boolean moves() { return (i & 1 << 24) == 0 || (i & 1 << 21) != 0; }
    private void base() { if (moves()) set(i >>> 16 & 15, () -> v.visitVarInsn(ILOAD, 10)); }
    private void single(Runnable o) {
        address(o); int d = i >>> 12 & 15; boolean small = (i & 1 << 22) != 0;
        if ((i & 1 << 20) != 0) { v.visitVarInsn(ALOAD, 4); v.visitVarInsn(ILOAD, 9); op(small ? "b" : "w", "([BI)I"); v.visitVarInsn(ISTORE, 11); base(); set(d, () -> v.visitVarInsn(ILOAD, 11)); }
        else { v.visitVarInsn(ALOAD, 4); v.visitVarInsn(ILOAD, 9); r(d); op(small ? "b" : "w", "([BII)V"); base(); }
    }
    private void extra() {
        int k = i >>> 5 & 3, d = i >>> 12 & 15, n = i >>> 16 & 15; boolean load = (i & 1 << 20) != 0;
        if (k == 0) { int o = i >>> 21 & 15, s = i >>> 8 & 15, x = i & 15; if (load || o != 0 && o != 1 && o != 3) { ask(); return; } set(n, () -> { if (o == 3) r(d); r(x); r(s); v.visitInsn(IMUL); if (o == 1) { r(d); v.visitInsn(IADD); } if (o == 3) v.visitInsn(ISUB); }); return; }
        if (!load && k != 1) { if (moves()) { ask(); return; } address(() -> { if ((i & 1 << 22) != 0) push(i >>> 4 & 0xf0 | i & 15); else r(i & 15); }); for (int j = 0; j < 2; j++) { int q = j; if (k == 2) set(d + j, () -> { v.visitVarInsn(ALOAD, 4); v.visitVarInsn(ILOAD, 9); push(4 * q); v.visitInsn(IADD); op("w", "([BI)I"); }); else { v.visitVarInsn(ALOAD, 4); v.visitVarInsn(ILOAD, 9); push(4 * q); v.visitInsn(IADD); r(d + j); op("w", "([BII)V"); } } return; }
        address(() -> { if ((i & 1 << 22) != 0) push(i >>> 4 & 0xf0 | i & 15); else r(i & 15); });
        if (load) { v.visitVarInsn(ALOAD, 4); v.visitVarInsn(ILOAD, 9); op(k == 1 ? "h" : k == 2 ? "sb" : "sh", "([BI)I"); v.visitVarInsn(ISTORE, 11); base(); set(d, () -> v.visitVarInsn(ILOAD, 11)); } else { v.visitVarInsn(ALOAD, 4); v.visitVarInsn(ILOAD, 9); r(d); op("h", "([BII)V"); base(); }
    }
    private void media() {
        int d = i >>> 12 & 15, n = i >>> 16 & 15, k = i >>> 20 & 31, lo = i >>> 7 & 31, wd = (i >>> 16 & 31) + 1;
        if (k >= 0x1e) set(d, () -> { r(i & 15); push(32 - lo - wd); v.visitInsn(ISHL); push(32 - wd); v.visitInsn(IUSHR); }); else if ((k == 0x0e || k == 0x0f) && (i & 0xff0) == 0x70 && n == 15) set(d, () -> { r(i & 15); push(k == 0x0e ? 255 : 0xffff); v.visitInsn(IAND); }); else ask();
    }
    private void block() {
        int n = i >>> 16 & 15, list = i & 0xffff, k = Integer.bitCount(list); boolean up = (i & 1 << 23) != 0, before = (i & 1 << 24) != 0, back = (i & 1 << 21) != 0, load = (i & 1 << 20) != 0; if ((list & 0x8000) != 0 || back && (list >>> n & 1) != 0 || n == 15) { ask(); return; }
        int o = up ? before ? 4 : 0 : before ? -4 * k : 4 - 4 * k; r(n); v.visitVarInsn(ISTORE, 9);
        for (int j = 0; j < 15; j++) if ((list >>> j & 1) != 0) { int off = o; if (load) set(j, () -> { v.visitVarInsn(ALOAD, 4); v.visitVarInsn(ILOAD, 9); push(off); v.visitInsn(IADD); op("w", "([BI)I"); }); else { v.visitVarInsn(ALOAD, 4); v.visitVarInsn(ILOAD, 9); push(off); v.visitInsn(IADD); r(j); op("w", "([BII)V"); } o += 4; }
        if (back) set(n, () -> { v.visitVarInsn(ILOAD, 9); push(up ? 4 * k : -4 * k); v.visitInsn(IADD); });
    }
    private void numbers() {
        boolean dbl = (i & 256) != 0; int sd = i >>> 11 & 30 | i >>> 22 & 1, sn = i >>> 15 & 30 | i >>> 7 & 1, sm = i << 1 & 30 | i >>> 5 & 1;
        if ((i >>> 25 & 7) == 6) {
            if ((i >>> 9 & 7) != 5 || (i & 1 << 24) == 0 || (i & 1 << 21) != 0) { askNumbers(); return; } int o = (i & 1 << 23) != 0 ? 4 * (i & 255) : -4 * (i & 255), k = dbl ? 2 * (i >>> 12 & 15 | i >>> 18 & 16) : sd;
            for (int j = 0; j < (dbl ? 2 : 1); j++) { int q = o + 4 * j; if ((i & 1 << 20) != 0) { v.visitVarInsn(ALOAD, 3); push(k + j); v.visitVarInsn(ALOAD, 4); r(i >>> 16 & 15); push(q); v.visitInsn(IADD); op("w", "([BI)I"); v.visitInsn(IASTORE); } else { v.visitVarInsn(ALOAD, 4); r(i >>> 16 & 15); push(q); v.visitInsn(IADD); v.visitVarInsn(ALOAD, 3); push(k + j); v.visitInsn(IALOAD); op("w", "([BII)V"); } } return;
        }
        if ((i & 16) != 0) { if ((i & 0x0ffffff0) == 0x0ef1fa10) { ask(); return; } if ((i & 0x0fe00f7f) == 0x0e000a10) { int t = i >>> 12 & 15; if ((i & 1 << 20) != 0) set(t, () -> { v.visitVarInsn(ALOAD, 3); push(sn); v.visitInsn(IALOAD); }); else { v.visitVarInsn(ALOAD, 3); push(sn); r(t); v.visitInsn(IASTORE); } return; } askNumbers(); return; }
        if (!dbl) { int k = i >>> 20 & 11; boolean s = (i & 64) != 0; String f = k == 0 ? s ? "mls" : "mla" : k == 2 && !s ? "mul" : k == 3 ? s ? "sub" : "add" : k == 8 && !s ? "div" : null; if (f != null) { v.visitVarInsn(ALOAD, 3); push(sd); push(sn); push(sm); op(f, "([IIII)V"); return; } if (k == 11 && s && (i >>> 16 & 15) == 0 && (i & 128) == 0) { v.visitVarInsn(ALOAD, 3); push(sd); v.visitVarInsn(ALOAD, 3); push(sm); v.visitInsn(IALOAD); v.visitInsn(IASTORE); return; } }
        askNumbers();
    }
    /** like ask, for instructions that leave the flags alone */
    private void askNumbers() { interpret(); }
}
