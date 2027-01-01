package emu;

import java.io.IOException;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

/** The simulated car: a stand-in for every car service (DSI interface) the HMI asks for. What it says is in a readable car file;
 *  everything the file does not cover stays silent and is listed by unanswered(). */
public final class CarSim implements AutoCloseable {
    /** finds the listeners the HMI has registered for answers, as Audi's adapter does */
    public interface Listeners { Object[] of(String listenerClass, int instance); }
    public static volatile CarSim current;

    /** one thing the car says: a changed value (update...) or a direct reply */
    private record Rule(Method send, List<Object> args, boolean value) { }
    private record Struct(String name, List<Object> args) { }
    private record Arr(List<Object> items) { }
    private record Text(String s) { }

    private final ClassLoader audi; private final Map<String, Class<?>> types = new ConcurrentHashMap<>(); private final Map<String, Rule> notify = new HashMap<>(); private final Map<String, List<Rule>> answer = new HashMap<>();
    private final Map<String, Object> settings = new ConcurrentHashMap<>(); private final Map<String, Integer> silent = new ConcurrentHashMap<>();
    /** who subscribed to which value, by service instance and value */
    private final Map<String, Set<Object>> subscribers = new ConcurrentHashMap<>(); private final Map<String, Object[]> changed = new ConcurrentHashMap<>();
    private final Map<String, Object> services = new ConcurrentHashMap<>(); private volatile Listeners listeners = (n, i) -> new Object[0];
    /** one thread per service, as in Audi's adapter: a program may wait for one service inside the answer of another */
    private final Map<String, ExecutorService> threads = new ConcurrentHashMap<>(); private volatile boolean closed;

    private CarSim(ClassLoader l) { audi = l; }
    public void listeners(Listeners l) { listeners = l; }
    /** use the listeners registered in this OSGi context (org.osgi.framework.BundleContext), as Audi's ListenerTrackerOSGi does */
    public void listenersFrom(Object context) throws ReflectiveOperationException {
        Class<?> bc = audi.loadClass("org.osgi.framework.BundleContext"), sr = audi.loadClass("org.osgi.framework.ServiceReference"); Method find = bc.getMethod("getServiceReferences", String.class, String.class), get = bc.getMethod("getService", sr), prop = sr.getMethod("getProperty", String.class);
        listeners = (name, instance) -> { List<Object> r = new ArrayList<>(); try { Object[] all = (Object[]) find.invoke(context, "org.dsi.ifc.base.DSIListener", null); if (all != null) for (Object s : all) if (name.equals(prop.invoke(s, "DEVICE_NAME")) && prop.invoke(s, "DEVICE_INSTANCE") instanceof Number n && n.intValue() == instance) { Object o = get.invoke(context, s); if (o != null) r.add(o); } } catch (ReflectiveOperationException e) { problems.accept(e); } return r.toArray(); };
    }
    /** what the HMI asked for and got no answer to, most frequent first */
    public List<String> unanswered() { return silent.entrySet().stream().sorted((a, b) -> a.getValue().equals(b.getValue()) ? a.getKey().compareTo(b.getKey()) : b.getValue() - a.getValue()).map(e -> e.getKey() + " (" + e.getValue() + "x)").toList(); }
    @Override public void close() { closed = true; threads.values().forEach(ExecutorService::shutdownNow); }

    // ------------------------------------------------------------ the car file
    private static final Pattern LINE = Pattern.compile("(notify|answer|setting|carmenu|unit)\\s+(.*)");
    public static CarSim load(Path file, ClassLoader audi) throws EmuException {
        CarSim c = new CarSim(audi); List<String> lines; try { lines = Files.readAllLines(file); } catch (IOException e) { throw new EmuException("Cannot read the car description " + file); }
        for (int n = 1; n <= lines.size(); n++) { String l = lines.get(n - 1).replaceFirst("(^|\\s)#.*", "").strip(); if (l.isEmpty()) continue;
            try { Matcher m = LINE.matcher(l); if (!m.matches()) throw new EmuException("expected notify, answer, setting, carmenu or unit: " + l); c.rule(m.group(1), m.group(2)); } catch (EmuException e) { throw new EmuException(file.getFileName() + " line " + n + ": " + e.getMessage()); } }
        return c;
    }
    private void rule(String kind, String s) throws EmuException {
        if (kind.equals("unit")) {
            String[] w = s.strip().split("\\s+without\\s+", 2); Class<?> u = type(w[0]); Set<String> not = w.length < 2 ? Set.of() : new LinkedHashSet<>(List.of(w[1].strip().split("\\s*,\\s*"))), known = new HashSet<>(); for (Method m : listenerOf(u).getMethods()) if (m.getName().contains("ViewOption")) for (Class<?> c : m.getParameterTypes()) options(c, known, 0);
            for (String n : not) if (!known.contains(n)) throw new EmuException(u.getSimpleName() + " has no view option called " + n); units.put(u.getSimpleName(), not); Guard.note("assumed", u.getSimpleName() + " is a simple control unit that offers everything" + (not.isEmpty() ? "" : " but " + String.join(", ", not))); return; }
        String[] p = s.split(kind.equals("answer") ? "\\s*->\\s*" : "\\s*=\\s*", 2); if (p.length < 2) throw new EmuException("something is missing after: " + s);
        if (kind.equals("carmenu")) { carMenu(p[0], p[1]); return; }
        if (kind.equals("setting")) { Object v = parse(p[1]).get(0); settings.put(p[0], v); return; }
        String one = ""; Matcher of = Pattern.compile("(\\w+)#(\\d+)\\.(.*)").matcher(p[0]); if (of.matches()) { one = of.group(2) + "#"; p[0] = of.group(1) + "." + of.group(3); }      // Service#1.name: only the second of several devices
        int dot = p[0].indexOf('.'); if (dot < 0) throw new EmuException("expected Service.name, not " + p[0]); Class<?> t = type(p[0].substring(0, dot)), li = listenerOf(t); String name = p[0].substring(dot + 1);
        if (kind.equals("notify")) { Rule r = valueRule(t, li, name, p[1], 0); notify.put(one + key(t, r.send.getName().substring(6)), r); }
        else {
            Method q = find(t, name, -1); if (q == null) throw new EmuException(t.getSimpleName() + " has no request called " + name); List<Rule> says = new ArrayList<>(); int given = q.getParameterCount();
            for (String part : p[1].split("\\s*;\\s*")) {
                Matcher v = Pattern.compile("(\\w+)\\s*=\\s*(.*)").matcher(part), r = Pattern.compile("(\\w+)\\((.*)\\)").matcher(part);
                if (v.matches()) says.add(valueRule(t, li, v.group(1), v.group(2), given));
                else if (r.matches()) { List<Object> a = parse(r.group(2)); Method m = find(li, r.group(1), a.size()); if (m == null) throw new EmuException("no answer " + r.group(1) + " with " + a.size() + " values"); check(m, a, t, given); says.add(new Rule(m, a, false)); }
                else throw new EmuException("expected reply(...) or value = ..., not " + part);
            }
            answer.put(key(t, q.getName()), says);
        }
    }
    /** which car menus this car has: one byte for each, kept under the number the real unit uses (NamespaceANP, ANP_CAR_FUNCTION_ADAPTATIONS_ALL) */
    private static final String CAR_MENUS = "28442848:101";
    private void carMenu(String name, String flags) throws EmuException {
        try { Class<?> c = audi.loadClass("de.audi.atip.base.IMenuCoding"); int at; try { at = c.getField("MFLG_" + name).getInt(null); } catch (NoSuchFieldException e) { throw new EmuException("Audi has no car menu called " + name); } if (!flags.matches("\\d+") || Integer.parseInt(flags) > 15) throw new EmuException("the flags of a car menu are 0 to 15, not " + flags);
            ((byte[]) settings.computeIfAbsent(CAR_MENUS, k -> { try { return new byte[c.getField("NUM_MENUFLAGS").getInt(null)]; } catch (ReflectiveOperationException e) { return new byte[56]; } }))[at] = Byte.parseByte(flags);
        } catch (ReflectiveOperationException e) { throw new EmuException("Audi's list of car menus cannot be read: " + e); }
    }
    private Rule valueRule(Class<?> t, Class<?> li, String name, String text, int given) throws EmuException {
        Method m = find(li, "update" + name, -1); if (m == null) throw new EmuException(t.getSimpleName() + " has no value called " + name); List<Object> a = parse(text); int want = m.getParameterCount() - 1;
        if (a.size() != want) throw new EmuException(name + " needs " + want + " value" + (want == 1 ? "" : "s") + ", not " + a.size()); check(m, a, t, given); return new Rule(m, a, true);
    }
    // ---- a simple control unit (the line "unit ..."): says that everything it knows is available, has all values at 0 or off, and keeps what is set
    private final Map<String, Set<String>> units = new ConcurrentHashMap<>();      // and what each one does not offer
    private static void options(Class<?> c, Set<String> to, int depth) { if (depth <= 4 && c.getName().startsWith("org.dsi.ifc.") && !c.getSimpleName().equals("CarViewOption")) for (Field f : c.getFields()) if (!Modifier.isStatic(f.getModifiers())) { to.add(f.getName()); options(f.getType(), to, depth + 1); } }
    /** a plain value of any type; offer = inside the "view options", where everything is available */
    private Object plain(Class<?> p, boolean offer, int depth, Set<String> not) throws ReflectiveOperationException {
        if (p == boolean.class) return offer; if (p == String.class) return ""; if (p.isArray()) return Array.newInstance(p.getComponentType(), 0); if (p.isPrimitive()) return Array.get(Array.newInstance(p, 1), 0); if (depth > 4 || !p.getName().startsWith("org.dsi.ifc.")) return null;
        if (p.getSimpleName().equals("CarViewOption")) return p.getConstructor(int.class, int.class).newInstance(offer ? 2 : 0, 0);      // 2 = accessible (MenuCtrl.VIS_VO), 0 = not there; no reason given
        Object o = p.getConstructor().newInstance(); for (Field f : p.getFields()) if (!Modifier.isStatic(f.getModifiers()) && !Modifier.isFinal(f.getModifiers()) && (offer || !f.getType().isPrimitive())) f.set(o, plain(f.getType(), offer && !not.contains(f.getName()), depth + 1, not)); return o;
    }
    private Object[] plain(Method update, Set<String> not) throws ReflectiveOperationException { Class<?>[] p = update.getParameterTypes(); Object[] a = new Object[p.length]; boolean offer = update.getName().contains("ViewOption"); for (int i = 0; i < p.length - 1; i++) a[i] = plain(p[i], offer, 0, not); a[p.length - 1] = 1; return a; }
    /** setX(...) of a simple control unit, when there is a value X of the same types */
    private Method kept(Class<?> t, Method set) { if (!units.containsKey(t.getSimpleName()) || !set.getName().startsWith("set")) return null; try { Method u = find(listenerOf(t), "update" + set.getName().substring(3), set.getParameterCount() + 1); return u != null && set.getParameterCount() > 0 && Arrays.equals(set.getParameterTypes(), Arrays.copyOf(u.getParameterTypes(), set.getParameterCount())) ? u : null; } catch (EmuException e) { return null; } }

    private static final Pattern NOW = Pattern.compile("now([+=-])(\\$?)(\\d+)");
    private void check(Method m, List<Object> a, Class<?> t, int given) throws EmuException { Object[] g = new Object[given]; for (int i = 0; i < a.size(); i++) if (a.get(i) instanceof Text n && NOW.matcher(n.s).matches()) { if (n.s.contains("$") && Integer.parseInt(n.s.substring(5)) > given) throw new EmuException("there is no request value for " + n.s); } else if (!(a.get(i) instanceof Text x && x.s.matches("\\$\\d+"))) value(a.get(i), m.getParameterTypes()[i], t, g); else if (Integer.parseInt(x.s.substring(1)) > given) throw new EmuException("the request has only " + given + " values, not " + x.s); }
    private static String key(Class<?> t, String n) { return t.getSimpleName() + "." + n.replace("_", "").toLowerCase(Locale.ROOT); }
    private static Method find(Class<?> t, String n, int count) { for (Method m : t.getMethods()) if (m.getName().equalsIgnoreCase(n) && (count < 0 || m.getParameterCount() == count)) return m; return null; }
    private Class<?> type(String simple) throws EmuException {
        Class<?> c = types.get(simple); if (c != null) return c;
        if (names == null) { Map<String, String> all = new HashMap<>(); if (audi instanceof java.net.URLClassLoader u) for (java.net.URL x : u.getURLs()) if (x.getPath().endsWith(".jar")) try (var z = new java.util.zip.ZipFile(new java.io.File(x.toURI()))) { z.stream().map(e -> e.getName()).filter(e -> e.startsWith("org/dsi/ifc/") && e.endsWith(".class")).forEach(e -> { String q = e.substring(0, e.length() - 6).replace('/', '.'); all.putIfAbsent(q.substring(q.lastIndexOf('.') + 1), q); }); } catch (Exception e) { } names = all; }
        String q = names.get(simple); if (q == null) throw new EmuException("Audi has no car service called " + simple); try { c = audi.loadClass(q); } catch (ClassNotFoundException e) { throw new EmuException("cannot load " + q); } types.put(simple, c); return c;
    }
    private volatile Map<String, String> names;
    private Class<?> listenerOf(Class<?> t) throws EmuException { try { return audi.loadClass(t.getName() + "Listener"); } catch (ClassNotFoundException e) { throw new EmuException(t.getSimpleName() + " has no listener"); } }

    // ---- values: 1, -1, true, "text", NAME, $1, null, Struct(a, b), [1, 2]
    private static List<Object> parse(String s) throws EmuException { int[] i = {0}; List<Object> r = list(s, i, (char) 0); return r; }
    private static List<Object> list(String s, int[] i, char end) throws EmuException {
        List<Object> r = new ArrayList<>();
        while (true) {
            while (i[0] < s.length() && (Character.isWhitespace(s.charAt(i[0])) || s.charAt(i[0]) == ',')) i[0]++;
            if (i[0] >= s.length()) { if (end != 0) throw new EmuException("missing " + end + " in " + s); return r; }
            char c = s.charAt(i[0]); if (c == end) { i[0]++; return r; }
            if (c == '[') { i[0]++; r.add(new Arr(list(s, i, ']'))); continue; }
            if (c == '"') { int e = s.indexOf('"', i[0] + 1); if (e < 0) throw new EmuException("missing \" in " + s); r.add(s.substring(i[0] + 1, e)); i[0] = e + 1; continue; }
            int b = i[0]; while (i[0] < s.length() && (Character.isLetterOrDigit(s.charAt(i[0])) || "_$.-+=".indexOf(s.charAt(i[0])) >= 0)) i[0]++; if (b == i[0]) throw new EmuException("cannot read " + s.substring(b)); String w = s.substring(b, i[0]);
            if (i[0] < s.length() && s.charAt(i[0]) == '(') { i[0]++; r.add(new Struct(w, list(s, i, ')'))); } else r.add(new Text(w));
        }
    }
    private Object value(Object v, Class<?> want, Class<?> service, Object[] given) throws EmuException {
        try {
            if (v instanceof String s) return s;
            if (v instanceof Arr a) { if (!want.isArray()) throw new EmuException("a list was given for " + want.getSimpleName()); Object r = Array.newInstance(want.getComponentType(), a.items.size()); for (int i = 0; i < a.items.size(); i++) Array.set(r, i, value(a.items.get(i), want.getComponentType(), service, given)); return r; }
            if (v instanceof Struct x) { Class<?> t = want.getSimpleName().equals(x.name) ? want : type(x.name); for (Constructor<?> k : t.getConstructors()) if (k.getParameterCount() == x.args.size()) { Object[] a = new Object[x.args.size()]; for (int i = 0; i < a.length; i++) a[i] = value(x.args.get(i), k.getParameterTypes()[i], service, given); return k.newInstance(a); } throw new EmuException(x.name + " cannot be made from " + x.args.size() + " values"); }
            String s = ((Text) v).s; if (s.matches("\\$\\d+")) { if (given == null || given.length < Integer.parseInt(s.substring(1))) throw new EmuException("there is no request value for " + s); Object g = given[Integer.parseInt(s.substring(1)) - 1]; return g == null && want.isPrimitive() ? Array.get(Array.newInstance(want, 1), 0) : want == int.class && g instanceof Boolean b ? (Object) (b ? 1 : 0) : g; } if (s.equals("null")) return null; if (want == boolean.class) { if (!s.matches("true|false")) throw new EmuException(s + " is not true or false"); return Boolean.valueOf(s); }
            Number n; if (s.matches("-?\\d+")) n = Long.valueOf(s); else if (s.matches("-?\\d+\\.\\d+")) n = Double.valueOf(s); else n = named(s, service);
            if (want == int.class && n instanceof Long g && g != g.intValue() && g > 0xFFFFFFFFL || want == short.class && n instanceof Long h && h != h.shortValue() || want == byte.class && n instanceof Long b && b != b.byteValue() && b > 255) fail(s, want);
            return want == long.class ? (Object) n.longValue() : want == float.class ? (Object) n.floatValue() : want == double.class ? (Object) n.doubleValue() : want == short.class ? (Object) n.shortValue() : want == byte.class ? (Object) n.byteValue() : want == int.class ? (Object) n.intValue() : fail(s, want);
        } catch (ReflectiveOperationException e) { throw new EmuException("cannot make this value: " + e); }
    }
    /** a name in capitals: from the service itself or from the Constants class beside it */
    private Number named(String s, Class<?> service) throws EmuException, IllegalAccessException {
        try { return (Number) service.getField(s).get(null); } catch (NoSuchFieldException e) { }
        try { return (Number) audi.loadClass(service.getPackageName() + ".Constants").getField(s).get(null); } catch (NoSuchFieldException | ClassNotFoundException e) { throw new EmuException(service.getSimpleName() + " has no name " + s); }
    }
    private static Object fail(String s, Class<?> want) throws EmuException { throw new EmuException(s + " does not fit " + want.getSimpleName()); }

    // ------------------------------------------------------------ the services
    public Object service(Class<?> dsi, int instance) { return services.computeIfAbsent(dsi.getName() + "#" + instance, k -> make(dsi, instance)); }
    private Object make(Class<?> t, int instance) {
        Map<Integer, String> attrs = new TreeMap<>(); for (Field f : t.getFields()) if (f.getName().startsWith("ATTR_") && f.getType() == int.class) try { attrs.put(f.getInt(null), f.getName().substring(5)); } catch (IllegalAccessException e) { }
        return Proxy.newProxyInstance(t.getClassLoader(), new Class<?>[]{t}, (p, m, a) -> {
            if (m.getDeclaringClass() == Object.class) return switch (m.getName()) { case "equals" -> p == a[0]; case "hashCode" -> System.identityHashCode(p); default -> "simulated " + t.getSimpleName() + "#" + instance; };
            if (m.getName().equals("setNotification") || m.getName().equals("clearNotification")) { Object l = a[a.length - 1]; int[] ids = a.length == 1 ? attrs.keySet().stream().mapToInt(Integer::intValue).toArray() : a[0] instanceof int[] x ? x : new int[]{(Integer) a[0]};
                for (int id : ids) if (attrs.containsKey(id)) { String k = instance + key(t, attrs.get(id)); if (m.getName().startsWith("clear")) subscribers.getOrDefault(k, new HashSet<>()).remove(l); else { subscribers.computeIfAbsent(k, x -> ConcurrentHashMap.newKeySet()).add(l); subscribed(t, instance, attrs.get(id), l); } } return null; }
            request(t, instance, m, a == null ? new Object[0] : a.clone()); Class<?> r = m.getReturnType(); return r.isPrimitive() && r != void.class ? Array.get(Array.newInstance(r, 1), 0) : null; });
    }
    private void subscribed(Class<?> t, int instance, String attr, Object l) {
        String ck = instance + key(t, attr); Rule r = notify.containsKey(instance + "#" + key(t, attr)) ? notify.get(instance + "#" + key(t, attr)) : notify.get(key(t, attr)); Method m = find(l.getClass(), "update" + attr.replace("_", ""), -1);
        boolean simple = r == null && units.containsKey(t.getSimpleName()); if (r == null && !simple && !changed.containsKey(ck)) silent.merge(t.getSimpleName() + "." + (m == null ? attr : Character.toLowerCase(m.getName().charAt(6)) + m.getName().substring(7)), 1, Integer::sum);
        // which value counts is decided when it is sent, not when it was asked for
        run(t, instance, () -> { Object[] now = changed.get(ck); if (now != null) find(listenerOf(t), "update" + attr.replace("_", ""), -1).invoke(l, now); else if (r != null) r.send.invoke(l, update(r, t, instance, null)); else if (simple) { Method u = find(listenerOf(t), "update" + attr.replace("_", ""), -1); u.invoke(l, plain(u, units.get(t.getSimpleName()))); } });
    }
private Object[] update(Rule r, Class<?> t, int instance, Object[] given) throws EmuException {
        Class<?>[] p = r.send.getParameterTypes(); Object[] a = new Object[r.args.size() + 1]; a[r.args.size()] = 1;      // 1 = ATTRVALIDFLAG_VALID
        for (int i = 0; i < r.args.size(); i++) { Matcher n = r.args.get(i) instanceof Text x ? NOW.matcher(x.s) : null; a[i] = n != null && n.matches() ? step(r, t, instance, i, n.group(1).charAt(0), n.group(2).isEmpty() ? Long.parseLong(n.group(3)) : ((Number) given[Integer.parseInt(n.group(3)) - 1]).longValue()) : value(r.args.get(i), p[i], t, given); } return a;
    }
    /** Audi's names for the ranges are not all regular */
    private static final Map<String, String> RANGE = Map.of("DSISound.surroundlevel", "DSISound.surrlevelrange");
    /** now+$3, now-$3: the present value plus or minus some steps; now=$3: a new value. All stay within the value's own range (bass within bassRange) */
    private Object step(Rule r, Class<?> t, int instance, int i, char how, long by) throws EmuException {
        String k = key(t, r.send.getName().substring(6)), kr = RANGE.getOrDefault(k, k + "range"); Object[] now = changed.get(instance + k), range = changed.get(instance + kr); Rule first = notify.get(k), limit = notify.get(kr); if (now == null && first != null) now = update(first, t, instance, null); if (range == null && limit != null) range = update(limit, t, instance, null);
        long old = now == null ? 0 : ((Number) now[i]).longValue(), v = how == '=' ? by : how == '+' ? old + by : old - by; if (range != null && range.length == 3) v = Math.max(((Number) range[0]).longValue(), Math.min(((Number) range[1]).longValue(), v)); return value(new Text(Long.toString(v)), r.send.getParameterTypes()[i], t, null);
    }
    private record Event(Class<?> service, Method send) { }
    private final Map<String, Event> events = new ConcurrentHashMap<>();
    /** look the value up now, so that event() never has to wait for Audi's class loader */
    void prepare(String service, String value, int count) throws EmuException { Class<?> t = type(service); Method m = find(listenerOf(t), "update" + value, count + 1); if (m == null) throw new EmuException(service + " has no value called " + value); events.put(service + "." + value, new Event(t, m)); }
    /** something happens in the car: whoever has subscribed to this value hears it now; it is not remembered */
    public void event(String service, int instance, String value, Object... args) {
        try { if (!events.containsKey(service + "." + value)) prepare(service, value, args.length); Event v = events.get(service + "." + value); Class<?> t = v.service; Method m = v.send; Object[] a = Arrays.copyOf(args, args.length + 1); a[args.length] = 1;
            run(t, instance, () -> { Set<Object> to = subscribers.getOrDefault(instance + key(t, value), Set.of()); if (to.isEmpty()) Guard.note("nobody listens", service + "." + value); for (Object l : to) m.invoke(l, a); });
        } catch (EmuException e) { throw new IllegalArgumentException(e.getMessage()); }
    }
    /** the car reports something new while the MMI runs, written as in the car file: Service.value = ...; it stays that way for whoever asks later */
    public void now(String line) throws EmuException {
        int e = line.indexOf('='); String[] p = { line.substring(0, e).strip(), line.substring(e + 1).strip() }; int one = 0; Matcher of = Pattern.compile("(\\w+)#(\\d+)\\.(.*)").matcher(p[0]); if (of.matches()) { one = Integer.parseInt(of.group(2)); p[0] = of.group(1) + "." + of.group(3); } final int device = one; int dot = p[0].indexOf('.'); Class<?> t = type(p[0].substring(0, dot)); Rule r = valueRule(t, listenerOf(t), p[0].substring(dot + 1), p[1], 0); String k = device + key(t, r.send.getName().substring(6));
        run(t, device, () -> { Object[] u = update(r, t, device, null); changed.put(k, u); for (Object l : subscribers.getOrDefault(k, Set.of())) r.send.invoke(l, u); });
    }
    /** the speed as a real car sends it: whole km/h, only when they change */
    public void drive(int kmh) throws EmuException { now("DSICarVehicleStates.dynamicVehicleInfoHighFrequent = DynamicVehicleInfoHighFrequent(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, CarBCSpeed(1, " + kmh + ", 0), 0, 0, 0, 0, 0, 0, CarBCSpeed(0, 0, 0))"); }
    private void request(Class<?> t, int instance, Method m, Object[] a) {
        List<Rule> says = answer.get(key(t, m.getName()));
        if (says != null) { run(t, instance, () -> { for (Rule r : says) if (r.value) { String k = instance + key(t, r.send.getName().substring(6)); Object[] u = update(r, t, instance, a); changed.put(k, u); for (Object l : subscribers.getOrDefault(k, Set.of())) r.send.invoke(l, u); }
                else { Object[] v = new Object[r.args.size()]; for (int i = 0; i < v.length; i++) v[i] = value(r.args.get(i), r.send.getParameterTypes()[i], t, a); tell(t, instance, r.send, v); } }); return; }
        if (t.getSimpleName().equals("DSIPersistence") && m.getName().matches("(read|write)(Int|Buffer|String|Array|StringArray)(Timeout)?")) { persist(t, instance, m.getName().replace("Timeout", ""), a); return; }
        Method keep = kept(t, m); if (keep != null) { run(t, instance, () -> { Object[] u = Arrays.copyOf(a, a.length + 1); u[a.length] = 1; String k = instance + key(t, keep.getName().substring(6)); changed.put(k, u); for (Object l : subscribers.getOrDefault(k, Set.of())) keep.invoke(l, u); }); return; }
        silent.merge(t.getSimpleName() + "." + m.getName(), 1, Integer::sum);
    }
    /** the car's stored settings; what the HMI writes is kept until the emulator stops */
    private void persist(Class<?> t, int instance, String name, Object[] a) {
        run(t, instance, () -> { Method m = find(listenerOf(t), name, -1); String k = a[0] + ":" + a[1]; if (name.startsWith("write")) { settings.put(k, a[2]); tell(t, instance, m, a[0], a[1], 0); return; }
            Object v = settings.get(k); Class<?> want = m.getParameterTypes()[2]; if (v instanceof Text || v instanceof Arr) settings.put(k, v = value(v, want, t, null)); boolean ok = v != null && (want.isPrimitive() || want.isInstance(v)) && (want != int.class || v instanceof Integer); if (!ok) Guard.note("setting not stored", k + " (" + name.substring(4).toLowerCase(Locale.ROOT) + ")"); if (v instanceof byte[] b) v = b.clone();
            tell(t, instance, m, a[0], a[1], ok ? v : want == int.class ? (Object) 0 : want == String.class ? "" : Array.newInstance(want.getComponentType(), 0), ok ? 0 : 2); });       // 2 = ERRORCODE_INVALID_KEY
    }
    private void tell(Class<?> t, int instance, Method m, Object... v) throws ReflectiveOperationException { Object[] to = listeners.of(t.getName() + "Listener", instance); if (to.length == 0) Guard.note("nobody listens", t.getSimpleName() + "." + m.getName()); for (Object l : to) if (m.getDeclaringClass().isInstance(l)) m.invoke(l, v); }
    private interface Job { void run() throws Exception; }
    private final Map<String, Long> busy = new ConcurrentHashMap<>();
    /** how long, in nanoseconds, Audi's software has been taking in the present message from this service; 0 when it is done with it */
    long busyFor(String service, int instance) { Long since = busy.get(service + "#" + instance); return since == null ? 0 : System.nanoTime() - since; }
    public static volatile java.util.function.Consumer<Throwable> problems = Throwable::printStackTrace;
    private void run(Class<?> t, int instance, Job j) { if (closed) return; try { threads.computeIfAbsent(t.getSimpleName() + "#" + instance, k -> Executors.newSingleThreadExecutor(r -> { Thread x = new Thread(r, "car " + k); x.setDaemon(true); return x; })).execute(() -> { String k = t.getSimpleName() + "#" + instance; busy.put(k, System.nanoTime()); try { j.run(); } catch (InvocationTargetException e) { problems.accept(e.getCause()); } catch (Exception e) { problems.accept(e); } finally { busy.remove(k); } }); } catch (RejectedExecutionException e) { } }
}
