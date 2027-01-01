package emu;

import java.net.*;

/** What the car's software gets when it makes a URLClassLoader: the same, but with the same redirections as the main loader. */
public class ChildLoader extends URLClassLoader {
    public ChildLoader(URL[] u) { super(u, UnitLoader.main()); }
    public ChildLoader(URL[] u, ClassLoader parent) { super(u, parent); }
    public ChildLoader(URL[] u, ClassLoader parent, URLStreamHandlerFactory f) { super(u, parent, f); }
    public static ChildLoader newInstance(URL[] u) { return new ChildLoader(u); }
    public static ChildLoader newInstance(URL[] u, ClassLoader parent) { return new ChildLoader(u, parent); }
    @Override protected Class<?> loadClass(String n, boolean r) throws ClassNotFoundException { return UnitLoader.inTheCar(super.loadClass(n, r)); }
    @Override protected Class<?> findClass(String n) throws ClassNotFoundException { byte[] b = UnitLoader.bytes(n, findResource(n.replace('.', '/') + ".class")); return defineClass(n, b, 0, b.length); }
}
