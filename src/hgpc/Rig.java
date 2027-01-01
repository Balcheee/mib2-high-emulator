package hgpc;

import java.io.*;
import java.lang.reflect.*;
import java.lang.reflect.Proxy;
import java.net.*;
import java.util.*;
import java.util.function.*;
import jdk.internal.org.objectweb.asm.*;
import jdk.internal.org.objectweb.asm.Type;
import static jdk.internal.org.objectweb.asm.Opcodes.*;

/** Loads Audi's converted classes, routes the native graphics calls to Hwg, and supplies stand-ins for car services. */
public class Rig {
    public interface Fn { Object call(Object self, Object[] args) throws Throwable; }
    public static final Map<String, Fn> on = new HashMap<>();                    // "Interface.method" -> behaviour
    public static final TreeMap<String, Integer> calls = new TreeMap<>();
    public static final Map<Class<?>, Object> made = new HashMap<>();
    public static Ldr L; static sun.misc.Unsafe U;

    public static class Ldr extends URLClassLoader {
        Ldr(URL[] u) { super(u, ClassLoader.getPlatformClassLoader()); }
        Class<?> def(String n, byte[] b) { return defineClass(n, b, 0, b.length); }
        @Override protected Class<?> findClass(String n) throws ClassNotFoundException {
            if (n.startsWith("hgpc.")) return Rig.class.getClassLoader().loadClass(n);
            if (!n.startsWith("fi.hybrid.")) return super.findClass(n);
            try (InputStream i = getResourceAsStream(n.replace('.', '/') + ".class")) { if (i == null) throw new ClassNotFoundException(n); return def(n, reroute(i.readAllBytes())); } catch (IOException e) { throw new ClassNotFoundException(n, e); }
        }
    }
    static final Set<String> have = new HashSet<>(); static { for (Method m : Hwg.class.getMethods()) have.add(m.getName() + Type.getMethodDescriptor(m)); }
    /** every native method of the graphics library becomes a call to Hwg.<Class>_<method> */
    public static byte[] reroute(byte[] in) {
        ClassReader r = new ClassReader(in); String cn = r.getClassName(), sn = cn.substring(cn.lastIndexOf('/') + 1); if (sn.indexOf('$') > 0) sn = sn.substring(sn.indexOf('$') + 1); String S = sn;
        ClassWriter w = new ClassWriter(r, ClassWriter.COMPUTE_MAXS);
        r.accept(new ClassVisitor(ASM8, w) {
            @Override public MethodVisitor visitMethod(int acc, String n, String d, String sig, String[] ex) {
                boolean lib = cn.endsWith("/JSEPlatform") && n.equals("initialize");
                if ((acc & ACC_NATIVE) == 0 && !lib) return super.visitMethod(acc, n, d, sig, ex);
                MethodVisitor v = super.visitMethod(acc & ~ACC_NATIVE, n, d, sig, ex); v.visitCode(); Type ret = Type.getReturnType(d); String t = S + "_" + n;
                if (lib) v.visitInsn(RETURN);
                else if (have.contains(t + d)) { int i = (acc & ACC_STATIC) != 0 ? 0 : 1; for (Type a : Type.getArgumentTypes(d)) { v.visitVarInsn(a.getOpcode(ILOAD), i); i += a.getSize(); } v.visitMethodInsn(INVOKESTATIC, "hgpc/Hwg", t, d, false); v.visitInsn(ret.getOpcode(IRETURN)); }
                else { v.visitLdcInsn(t + d); v.visitMethodInsn(INVOKESTATIC, "hgpc/Hwg", "miss", "(Ljava/lang/String;)V", false); switch (ret.getSort()) { case Type.VOID -> { } case Type.FLOAT -> v.visitInsn(FCONST_0); case Type.LONG -> v.visitInsn(LCONST_0); case Type.OBJECT, Type.ARRAY -> v.visitInsn(ACONST_NULL); default -> v.visitInsn(ICONST_0); } v.visitInsn(ret.getOpcode(IRETURN)); }
                v.visitMaxs(0, 0); v.visitEnd(); return null; }
        }, 0); return w.toByteArray();
    }

    // ---------------------------------------------------------------- stand-ins
    static final Object NONE = new Object();
    static Object value(Class<?> owner, Method m, Object self, Object[] a) throws Throwable {
        String k = owner.getSimpleName() + "." + m.getName(); synchronized (calls) { calls.merge(k, 1, Integer::sum); }
        Fn f = on.get(k); if (f == null) f = on.get(m.getDeclaringClass().getSimpleName() + "." + m.getName()); if (f != null) return f.call(self, a == null ? new Object[0] : a);
        return dflt(m.getReturnType());
    }
    static Object dflt(Class<?> r) {
        if (r == void.class) return null; if (made.containsKey(r)) return made.get(r); if (r == String.class) return "";
        if (r.isPrimitive()) return Array.get(Array.newInstance(r, 1), 0); if (r.isArray()) return Array.newInstance(r.getComponentType(), 0);
        if (r.getName().startsWith("java.") || Modifier.isFinal(r.getModifiers()) && !r.isInterface()) return null; return make(r);
    }
    public static Object make(String n) throws Exception { return make(L.loadClass(n)); }
    public static synchronized Object make(Class<?> t) {
        Object o = made.get(t); if (o != null) return o;
        try { o = t.isInterface() ? proxy(t) : mock(t); } catch (Throwable e) { System.out.println("cannot stand in for " + t + ": " + e); }
        made.put(t, o); return o;
    }
    static Object proxy(Class<?> t) { return Proxy.newProxyInstance(L, new Class<?>[]{t}, (p, m, a) -> m.getDeclaringClass() == Object.class
        ? switch (m.getName()) { case "equals" -> p == a[0]; case "hashCode" -> System.identityHashCode(p); default -> "stub:" + t.getSimpleName(); } : value(t, m, p, a)); }
    /** subclass overriding every overridable method, instantiated without running a constructor */
    static Object mock(Class<?> t) throws Exception {
        String sup = Type.getInternalName(t), nm = sup + "$StandIn", bf = "java/util/function/BiFunction"; Map<String, Method> ms = new LinkedHashMap<>(); Set<String> fin = new HashSet<>(); Deque<Class<?>> q = new ArrayDeque<>();
        for (Class<?> c = t; c != null && c != Object.class; c = c.getSuperclass()) q.add(c); for (Class<?> c = t; c != null; c = c.getSuperclass()) for (Class<?> i : c.getInterfaces()) q.add(i);
        while (!q.isEmpty()) { Class<?> c = q.poll(); if (c.isInterface()) q.addAll(List.of(c.getInterfaces())); for (Method m : c.getDeclaredMethods()) { int f = m.getModifiers(); String k = m.getName() + Type.getMethodDescriptor(m); if (Modifier.isStatic(f) || Modifier.isPrivate(f)) continue; if (Modifier.isFinal(f)) fin.add(k); else if (!fin.contains(k)) ms.putIfAbsent(k, m); } }
        ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS); w.visit(V1_4, ACC_PUBLIC, nm, null, sup, null); w.visitField(ACC_PUBLIC | ACC_STATIC, "H", "L" + bf + ";", null, null);
        for (var e : ms.entrySet()) { String d = Type.getMethodDescriptor(e.getValue()); Type r = Type.getReturnType(d); MethodVisitor v = w.visitMethod(ACC_PUBLIC, e.getValue().getName(), d, null, null); v.visitCode();
            v.visitFieldInsn(GETSTATIC, nm, "H", "L" + bf + ";"); v.visitVarInsn(ALOAD, 0); v.visitLdcInsn(e.getKey()); v.visitMethodInsn(INVOKEINTERFACE, bf, "apply", "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;", true);
            String box = switch (r.getSort()) { case Type.BOOLEAN -> "java/lang/Boolean"; case Type.CHAR -> "java/lang/Character"; default -> "java/lang/Number"; };
            switch (r.getSort()) { case Type.VOID -> { v.visitInsn(POP); v.visitInsn(RETURN); } case Type.OBJECT, Type.ARRAY -> { v.visitTypeInsn(CHECKCAST, r.getInternalName()); v.visitInsn(ARETURN); }
                default -> { v.visitTypeInsn(CHECKCAST, box); v.visitMethodInsn(INVOKEVIRTUAL, box, r.getClassName() + "Value", "()" + r.getDescriptor(), false); v.visitInsn(r.getOpcode(IRETURN)); } }
            v.visitMaxs(0, 0); v.visitEnd(); }
        w.visitEnd(); Class<?> c = L.def(nm.replace('/', '.'), w.toByteArray());
        c.getField("H").set(null, (BiFunction<Object, Object, Object>) (self, k) -> { try { return value(t, ms.get(k), self, null); } catch (RuntimeException | Error x) { throw x; } catch (Throwable x) { throw new RuntimeException(x); } });
        return U.allocateInstance(c);
    }

    // ---------------------------------------------------------------- reflection helpers
    public static Field field(Class<?> c, String n) throws Exception { for (; c != null; c = c.getSuperclass()) try { Field f = c.getDeclaredField(n); f.setAccessible(true); return f; } catch (NoSuchFieldException e) { } throw new NoSuchFieldException(n); }
    public static Object call(Object o, String n, Object... a) throws Throwable {
        for (Class<?> c = o instanceof Class<?> k ? k : o.getClass(); c != null; c = c.getSuperclass()) next: for (Method m : c.getDeclaredMethods()) { if (!m.getName().equals(n) || m.getParameterCount() != a.length) continue;
            Class<?>[] p = m.getParameterTypes(); for (int i = 0; i < a.length; i++) if (a[i] != null && !p[i].isPrimitive() && !p[i].isInstance(a[i]) || a[i] instanceof Integer && p[i] != int.class || p[i].isPrimitive() && !(a[i] instanceof Number || a[i] instanceof Boolean || a[i] instanceof Character)) continue next;
            m.setAccessible(true); try { return m.invoke(o instanceof Class<?> ? null : o, a); } catch (InvocationTargetException e) { throw e.getCause(); } } throw new NoSuchMethodException(o + "." + n); }
    public static void init(String... cp) throws Exception {
        Field uf = sun.misc.Unsafe.class.getDeclaredField("theUnsafe"); uf.setAccessible(true); U = (sun.misc.Unsafe) uf.get(null);
        URL[] u = new URL[cp.length]; for (int i = 0; i < cp.length; i++) u[i] = new File(cp[i]).toURI().toURL(); L = new Ldr(u); Thread.currentThread().setContextClassLoader(L); }
}
