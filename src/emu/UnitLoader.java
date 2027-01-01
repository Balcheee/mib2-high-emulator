package emu;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import jdk.internal.org.objectweb.asm.*;
import static jdk.internal.org.objectweb.asm.Opcodes.*;

/** Loads the unit's classes in the car's order (first one wins) and redirects the few calls that would touch the PC. */
public final class UnitLoader extends URLClassLoader {
    private static volatile UnitLoader main; private static volatile Set<String> carJava;
    static UnitLoader main() { return main; }
    /** without the car's list of Java classes: everything this PC's Java has is visible */
    public UnitLoader(List<Path> code, Path simClasses) { this(code, simClasses, null); }
    public UnitLoader(List<Path> code, Path simClasses, Set<String> javaClasses) { super(urls(code, simClasses), ClassLoader.getPlatformClassLoader()); hgpc.Hwg.path = UnitPaths::map; main = this; carJava = javaClasses; }

    /** the Java classes the car has: its own runtime (inside lsd.jxe) and the extension jars beside its Java engine */
    public static Set<String> carClasses(Path hmiJar, Path unit) throws EmuException {
        Set<String> r = new HashSet<>(); try { List<Path> jars = new ArrayList<>(List.of(hmiJar.resolveSibling("jre.jar"))); try (var w = java.nio.file.Files.walk(unit.resolve("ifs/jre/lib"))) { w.filter(p -> p.toString().endsWith(".jar")).forEach(jars::add); }
            for (Path j : jars) try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(j.toFile())) { z.stream().map(e -> e.getName()).filter(n -> n.endsWith(".class")).forEach(n -> r.add(n.substring(0, n.length() - 6).replace('/', '.'))); } } catch (IOException e) { throw new EmuException("Cannot read the car's own Java classes: " + e, e); }
        return r;
    }
    /** classes that this PC's Java needs for its own stand-in objects (java.lang.reflect.Proxy) */
    private static final Set<String> PROXY = Set.of("java.lang.invoke.MethodHandles", "java.lang.invoke.MethodHandles$Lookup", "java.lang.invoke.MethodType");
    static Class<?> inTheCar(Class<?> c) throws ClassNotFoundException {
        Set<String> has = carJava; ClassLoader l = c.getClassLoader(); if (has == null || l != null && l != ClassLoader.getPlatformClassLoader() || c.isArray() || has.contains(c.getName()) || PROXY.contains(c.getName()) || c.getName().startsWith("jdk.internal.reflect.")) return c;
        Guard.note("not in the car", c.getName()); throw new ClassNotFoundException(c.getName() + " (the car's Java does not have this class)");
    }
    @Override protected Class<?> loadClass(String n, boolean r) throws ClassNotFoundException { return inTheCar(super.loadClass(n, r)); }
    private static URL[] urls(List<Path> code, Path sim) { List<URL> u = new ArrayList<>(); try { u.add(sim.toUri().toURL()); for (Path p : code) u.add(p.toUri().toURL()); } catch (MalformedURLException e) { throw new IllegalArgumentException(e); } return u.toArray(new URL[0]); }

    @Override protected Class<?> findClass(String n) throws ClassNotFoundException {
        if (n.startsWith("hgpc.") || n.startsWith("emu.")) return UnitLoader.class.getClassLoader().loadClass(n);
        byte[] b = bytes(n, findResource(n.replace('.', '/') + ".class")); int d = n.lastIndexOf('.');
        if (d > 0 && getDefinedPackage(n.substring(0, d)) == null) try { definePackage(n.substring(0, d), null, null, null, null, null, null, null); } catch (IllegalArgumentException e) { }
        return defineClass(n, b, 0, b.length);
    }
    /** a class as the emulator lets it run */
    static byte[] bytes(String n, URL u) throws ClassNotFoundException {
        if (u == null) throw new ClassNotFoundException(n);
        try { byte[] b = Guard.bytes(u); if (n.startsWith("fi.hybrid.")) b = hgpc.Rig.reroute(b); return needed(b) ? rewrite(b) : b; } catch (IOException e) { throw new ClassNotFoundException(n, e); }
    }
    private static final String[] MARKS = {"java/io/File", "java/io/RandomAccessFile", "java/util/zip/ZipFile", "java/util/jar/JarFile", "java/net/", "javax/net/", "java/nio/channels/", "java/lang/Runtime", "java/lang/System", "java/lang/ProcessBuilder", "java/io/Print"};
    private static boolean needed(byte[] b) { String s = new String(b, StandardCharsets.ISO_8859_1); for (String m : MARKS) if (s.contains(m)) return true; boolean[] f = {false}; new ClassReader(b).accept(new ClassVisitor(ASM8) { @Override public MethodVisitor visitMethod(int a, String n, String d, String g, String[] e) { f[0] |= (a & ACC_NATIVE) != 0; return null; } }, ClassReader.SKIP_CODE); return f[0]; }

    private static final Set<String> FILES = Set.of("java/io/File", "java/io/FileInputStream", "java/io/FileOutputStream", "java/io/FileReader", "java/io/FileWriter", "java/io/RandomAccessFile", "java/util/zip/ZipFile", "java/util/jar/JarFile", "java/io/PrintWriter", "java/io/PrintStream"),
        SOCKETS = Set.of("java/net/Socket", "java/net/ServerSocket", "java/net/DatagramSocket", "java/net/MulticastSocket"), SHOWS = Set.of("getPath", "getAbsolutePath", "getCanonicalPath");
    private static final String G = "emu/Guard", P = "emu/UnitPaths", S = "Ljava/lang/String;";

    static byte[] rewrite(byte[] in) {
        ClassReader r = new ClassReader(in); ClassWriter w = new ClassWriter(r, ClassWriter.COMPUTE_MAXS); String cls = r.getClassName();
        // a class loader made by the car's software must redirect as well
        ClassVisitor out = new jdk.internal.org.objectweb.asm.commons.ClassRemapper(w, new jdk.internal.org.objectweb.asm.commons.SimpleRemapper("java/net/URLClassLoader", "emu/ChildLoader"));
        r.accept(new ClassVisitor(ASM8, out) { @Override public MethodVisitor visitMethod(int acc, String mn, String md, String sig, String[] ex) {
            if ((acc & ACC_NATIVE) != 0) { MethodVisitor v = super.visitMethod(acc & ~ACC_NATIVE, mn, md, sig, ex); v.visitCode(); v.visitLdcInsn(cls.replace('/', '.') + "." + mn); v.visitMethodInsn(INVOKESTATIC, G, "nativeCall", "(" + S + ")V", false); Type t = Type.getReturnType(md);
                switch (t.getSort()) { case Type.VOID -> { } case Type.LONG -> v.visitInsn(LCONST_0); case Type.DOUBLE -> v.visitInsn(DCONST_0); case Type.FLOAT -> v.visitInsn(FCONST_0); case Type.OBJECT, Type.ARRAY -> v.visitInsn(ACONST_NULL); default -> v.visitInsn(ICONST_0); } v.visitInsn(t.getOpcode(IRETURN)); v.visitMaxs(0, 0); v.visitEnd(); return null; }
            return new MethodVisitor(ASM8, super.visitMethod(acc, mn, md, sig, ex)) {
                void refuse(String how, String what) { super.visitLdcInsn(what + " in " + cls.replace('/', '.')); super.visitMethodInsn(INVOKESTATIC, G, how, "(" + S + ")V", false); }
                void map() { super.visitMethodInsn(INVOKESTATIC, P, "map", "(" + S + ")" + S, false); }
                @Override public void visitFieldInsn(int op, String o, String n, String d) { if (o.equals("java/io/File") && n.startsWith("separator")) { if (n.endsWith("Char")) super.visitIntInsn(BIPUSH, '/'); else super.visitLdcInsn("/"); } else if (o.equals("java/io/File") && n.startsWith("pathSeparator")) { if (n.endsWith("Char")) super.visitIntInsn(BIPUSH, ':'); else super.visitLdcInsn(":"); } else super.visitFieldInsn(op, o, n, d); }
                @Override public void visitMethodInsn(int op, String o, String n, String d, boolean itf) {
                    if (n.equals("<init>")) {
                        if (o.equals("java/io/File") && (d.equals("(" + S + S + ")V") || d.equals("(Ljava/io/File;" + S + ")V"))) { super.visitMethodInsn(INVOKESTATIC, P, "join", d.replace(")V", ")" + S), false); super.visitMethodInsn(op, o, n, "(" + S + ")V", false); return; }
                        if (o.equals("java/io/File") && d.equals("(Ljava/net/URI;)V")) { super.visitMethodInsn(INVOKESTATIC, P, "uri", "(Ljava/net/URI;)" + S, false); super.visitMethodInsn(op, o, n, "(" + S + ")V", false); return; }
                        if (FILES.contains(o)) { if (d.equals("(" + S + ")V")) map(); else if (d.startsWith("(" + S) && Type.getArgumentTypes(d).length == 2 && Type.getArgumentTypes(d)[1].getSize() == 1) { super.visitInsn(SWAP); map(); super.visitInsn(SWAP); } }
                        else if (SOCKETS.contains(o)) refuse("network", o.substring(9));
                    } else switch (o + "." + n) {
                        case "java/lang/System.getProperty" -> { super.visitMethodInsn(INVOKESTATIC, G, "property", d, false); return; }
                        case "java/lang/System.getSecurityManager" -> { super.visitMethodInsn(INVOKESTATIC, G, "securityManager", d, false); return; }
                        case "java/io/File.getParent" -> { super.visitMethodInsn(INVOKESTATIC, P, "parent", "(Ljava/io/File;)" + S, false); return; }
                        case "java/io/File.getParentFile" -> { super.visitMethodInsn(INVOKESTATIC, P, "parentFile", "(Ljava/io/File;)Ljava/io/File;", false); return; }
                        case "java/io/File.listRoots" -> { super.visitMethodInsn(INVOKESTATIC, P, "roots", d, false); return; }
                        case "java/lang/System.exit" -> { super.visitMethodInsn(INVOKESTATIC, G, "exit", "(I)V", false); return; }
                        case "java/lang/Runtime.exit", "java/lang/Runtime.halt" -> { super.visitMethodInsn(INVOKESTATIC, G, "exit", "(Ljava/lang/Runtime;I)V", false); return; }
                        case "java/lang/System.loadLibrary", "java/lang/System.load" -> { super.visitMethodInsn(INVOKESTATIC, G, "library", "(" + S + ")V", false); return; }
                        case "java/lang/Runtime.exec", "java/lang/ProcessBuilder.start" -> refuse("program", "a program");
                        case "java/net/InetAddress.getByName" -> { super.visitMethodInsn(INVOKESTATIC, G, "address", "(" + S + ")Ljava/net/InetAddress;", false); return; }
                        case "java/net/InetAddress.getAllByName", "java/nio/channels/SocketChannel.open", "java/nio/channels/ServerSocketChannel.open", "java/nio/channels/DatagramChannel.open", "javax/net/SocketFactory.createSocket", "javax/net/ssl/SSLSocketFactory.createSocket", "javax/net/ServerSocketFactory.createServerSocket" -> refuse("network", n);
                        case "java/net/URL.openStream" -> { super.visitMethodInsn(INVOKESTATIC, G, "openStream", "(Ljava/net/URL;)Ljava/io/InputStream;", false); return; }
                        case "java/net/URL.openConnection" -> { if (d.startsWith("()")) { super.visitMethodInsn(INVOKESTATIC, G, "openConnection", "(Ljava/net/URL;)Ljava/net/URLConnection;", false); return; } refuse("network", n); }
                        default -> { }
                    }
                    super.visitMethodInsn(op, o, n, d, itf);
                    if (op == INVOKEVIRTUAL && o.equals("java/io/File") && SHOWS.contains(n)) super.visitMethodInsn(INVOKESTATIC, P, "unmap", "(" + S + ")" + S, false);
                } }; } }, 0);
        return w.toByteArray();
    }
}
