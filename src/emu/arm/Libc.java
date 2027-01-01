package emu.arm;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Function;

/** The functions of QNX's C library that the 3D library uses, written in Java. */
public final class Libc {
    public final Map<String, Arm.Host> f = new HashMap<>();
    private final Consumer<String> log;
    private final Function<String, Path> files;
    private Library l;

    /** @param files where a file of the unit is on this PC; null if it may not be opened */
    public Libc(Function<String, Path> files, Consumer<String> log) { this.files = files; this.log = log; memory(); text(); numbers(); files(); threads(); system(); }
    public void use(Library l) { this.l = l; }

    /** variables of the C library: the kinds of the characters (as Dinkum has them) and the standard files */
    Map<String, Integer> data() {
        int t = l.alloc(600), p = l.alloc(8); l.clear(t, 600); java.nio.ByteBuffer b = ByteBuffer.wrap(l.memory).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (int c = 0; c < 128; c++) { int k = c >= '0' && c <= '9' ? 0x21 : c >= 'a' && c <= 'f' ? 0x11 : c >= 'A' && c <= 'F' ? 3 : c >= 'a' && c <= 'z' ? 0x10 : c >= 'A' && c <= 'Z' ? 2 : c == ' ' ? 4 : c >= 9 && c <= 13 ? 0x40 : c < 32 || c == 127 ? 0x80 : 8; b.putShort(t + 2 + 2 * c, (short) k); }
        b.putInt(p, t + 2); int out = l.alloc(128), err = l.alloc(128), flt = l.alloc(64); l.clear(flt, 64); return Map.of("_Ctype", p, "_Stdout", out, "_Stderr", err, "_Flt", flt);
    }

    private interface Whole { int of(Arm a) throws Exception; }
    private interface Single { double of(double x); }
    private void add(String name, Whole w) { f.put(name, a -> a.r[0] = w.of(a)); }
    private void single(String name, Single s) { f.put(name, a -> a.r[0] = Float.floatToRawIntBits((float) s.of(Float.intBitsToFloat(a.r[0])))); }
    private static double d(Arm a, int i) { return Double.longBitsToDouble(a.r[i] & 0xffffffffL | (long) a.r[i + 1] << 32); }
    private static void ret(Arm a, double x) { long q = Double.doubleToRawLongBits(x); a.r[0] = (int) q; a.r[1] = (int) (q >>> 32); }
    private int length(int s) { int e = s; while (l.memory[e] != 0) e++; return e - s; }

    // ---- memory and text
    private void memory() {
        add("malloc", a -> l.alloc(a.r[0])); f.put("free", a -> l.free(a.r[0])); add("realloc", a -> l.realloc(a.r[0], a.r[1]));
        add("memcpy", a -> { System.arraycopy(a.m, a.r[1], a.m, a.r[0], a.r[2]); return a.r[0]; }); add("memset", a -> { java.util.Arrays.fill(a.m, a.r[0], a.r[0] + a.r[2], (byte) a.r[1]); return a.r[0]; });
        add("memcmp", a -> compare(a, a.r[0], a.r[1], a.r[2], false));
    }
    private static int compare(Arm a, int x, int y, int n, boolean text) { for (int i = 0; i != n; i++) { int p = a.b(x + i), q = a.b(y + i); if (p != q) return p - q; if (text && p == 0) return 0; } return 0; }
    private void text() {
        add("strlen", a -> length(a.r[0])); add("strcmp", a -> compare(a, a.r[0], a.r[1], -1, true)); add("strncmp", a -> compare(a, a.r[0], a.r[1], a.r[2], true));
        add("strcpy", a -> { System.arraycopy(a.m, a.r[1], a.m, a.r[0], length(a.r[1]) + 1); return a.r[0]; }); add("strcat", a -> { System.arraycopy(a.m, a.r[1], a.m, a.r[0] + length(a.r[0]), length(a.r[1]) + 1); return a.r[0]; });
        add("strncpy", a -> { int n = Math.min(length(a.r[1]), a.r[2]); System.arraycopy(a.m, a.r[1], a.m, a.r[0], n); l.clear(a.r[0] + n, a.r[2] - n); return a.r[0]; });
        add("strncat", a -> { int n = Math.min(length(a.r[1]), a.r[2]), to = a.r[0] + length(a.r[0]); System.arraycopy(a.m, a.r[1], a.m, to, n); a.m[to + n] = 0; return a.r[0]; });
        add("strchr", a -> { int p = a.r[0]; while (true) { if (a.m[p] == (byte) a.r[1]) return p; if (a.m[p++] == 0) return 0; } });
        add("strstr", a -> { int i = l.text(a.r[0]).indexOf(l.text(a.r[1])); return i < 0 ? 0 : a.r[0] + i; }); add("strerror", a -> l.put("error " + a.r[0]));
        add("atoi", a -> { java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\s*([-+]?\\d+)").matcher(l.text(a.r[0])); return m.lookingAt() ? (int) Long.parseLong(m.group(1)) : 0; });
        add("itoa", a -> { put(a, a.r[1], Integer.toString(a.r[0], a.r[2])); return a.r[1]; });
        f.put("strtod", a -> { java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\s*([-+]?(\\d+\\.?\\d*|\\.\\d+)([eE][-+]?\\d+)?)").matcher(l.text(a.r[0])); boolean is = m.lookingAt(); if (a.r[1] != 0) a.w(a.r[1], a.r[0] + (is ? m.end() : 0)); ret(a, is ? Double.parseDouble(m.group(1)) : 0); });
        add("sprintf", a -> { String s = format(a, l.text(a.r[1]), 2); put(a, a.r[0], s); return s.length(); });
        add("printf", a -> { String s = format(a, l.text(a.r[0]), 1); log.accept(s.stripTrailing()); return s.length(); }); add("fprintf", a -> { String s = format(a, l.text(a.r[1]), 2); log.accept(s.stripTrailing()); return s.length(); });
        add("puts", a -> { log.accept(l.text(a.r[0])); return 1; }); add("fputc", a -> a.r[0]); add("sscanf", this::scan);
        f.put("qsort", a -> { int at = a.r[0], n = a.r[1], w = a.r[2], by = a.r[3], x = l.alloc(w), y = l.alloc(w); byte[][] e = new byte[n][]; for (int i = 0; i < n; i++) e[i] = java.util.Arrays.copyOfRange(a.m, at + i * w, at + (i + 1) * w);
            java.util.Arrays.sort(e, (p, q) -> { System.arraycopy(p, 0, a.m, x, w); System.arraycopy(q, 0, a.m, y, w); try { return a.call(by, x, y); } catch (Exception t) { throw new IllegalStateException(t); } }); for (int i = 0; i < n; i++) System.arraycopy(e[i], 0, a.m, at + i * w, w); l.free(x); l.free(y); });
    }
    private void put(Arm a, int at, String s) { byte[] b = s.getBytes(StandardCharsets.ISO_8859_1); System.arraycopy(b, 0, a.m, at, b.length); a.m[at + b.length] = 0; }
    /** the arguments behind the fixed ones: r0 to r3, then the stack; a double begins at an even number */
    private static int word(Arm a, int k) { return k < 4 ? a.r[k] : a.w(a.r[13] + 4 * (k - 4)); }
    private String format(Arm a, String t, int k) {
        StringBuilder b = new StringBuilder(); java.util.regex.Matcher m = java.util.regex.Pattern.compile("%([-+ 0#]*)(\\*|\\d*)(?:\\.(\\*|\\d*))?(hh|h|ll|l|z|t|j|L)?([a-zA-Z%])").matcher(t); int from = 0;
        while (m.find()) {
            b.append(t, from, m.start()); from = m.end(); char c = m.group(5).charAt(0); if (c == '%') { b.append('%'); continue; }
            String flags = m.group(1), w = m.group(2), p = m.group(3); if ("*".equals(w)) { int x = word(a, k++); w = "" + Math.abs(x); if (x < 0) flags += "-"; } if ("*".equals(p)) p = "" + word(a, k++); int prec = p == null ? -1 : p.isEmpty() ? 0 : Integer.parseInt(p); String s;
            switch (c) {
                case 's' -> { int x = word(a, k++); s = x == 0 ? "(null)" : l.text(x); if (prec >= 0 && s.length() > prec) s = s.substring(0, prec); }
                case 'c' -> s = "" + (char) (word(a, k++) & 255);
                case 'd', 'i', 'u', 'x', 'X', 'p', 'o' -> { long x; if ("ll".equals(m.group(4))) { k += k & 1; x = word(a, k) & 0xffffffffL | (long) word(a, k + 1) << 32; k += 2; } else { int y = word(a, k++); x = c == 'd' || c == 'i' ? y : y & 0xffffffffL; } s = c == 'x' || c == 'p' ? Long.toHexString(x) : c == 'X' ? Long.toHexString(x).toUpperCase() : c == 'o' ? Long.toOctalString(x) : Long.toString(x); while (prec > s.length()) s = "0" + s; if (flags.contains("#") && c == 'x') s = "0x" + s; if (flags.contains("+") && x >= 0) s = "+" + s; }
                default -> { k += k & 1; double x = Double.longBitsToDouble(word(a, k) & 0xffffffffL | (long) word(a, k + 1) << 32); k += 2; s = Double.isFinite(x) ? String.format(java.util.Locale.ROOT, "%." + (prec < 0 ? 6 : prec) + (c == 'g' || c == 'G' ? 'f' : c), x) : "" + x; if (c == 'g' && s.contains(".")) s = s.replaceAll("\\.?0+$", ""); }
            }
            int width = w.isEmpty() ? 0 : Integer.parseInt(w); while (s.length() < width) s = flags.contains("-") ? s + " " : flags.contains("0") && c != 's' ? s.startsWith("-") ? "-0" + s.substring(1) : "0" + s : " " + s; b.append(s);
        }
        return b.append(t.substring(from)).toString();
    }
    private int scan(Arm a) {
        String in = l.text(a.r[0]), t = l.text(a.r[1]); int p = 0, k = 2, got = 0;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i); if (Character.isWhitespace(c)) { while (p < in.length() && Character.isWhitespace(in.charAt(p))) p++; continue; } if (c != '%') { if (p >= in.length() || in.charAt(p) != c) return got; p++; continue; }
            int w = 0; i++; while (Character.isDigit(t.charAt(i))) w = w * 10 + t.charAt(i++) - '0'; while ("hl".indexOf(t.charAt(i)) >= 0) i++; c = t.charAt(i); if (c != 'c') while (p < in.length() && Character.isWhitespace(in.charAt(p))) p++;
            String re = switch (c) { case 'd', 'i', 'u' -> "[-+]?\\d+"; case 'x' -> "(0x)?[0-9a-fA-F]+"; case 'f', 'g', 'e' -> "[-+]?(\\d+\\.?\\d*|\\.\\d+)([eE][-+]?\\d+)?"; case 's' -> "\\S+"; default -> throw new UnsupportedOperationException("sscanf " + t); };
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(re).matcher(in).region(p, w > 0 ? Math.min(in.length(), p + w) : in.length()); if (!m.lookingAt()) return got; p = m.end(); int to = word(a, k++); got++;
            switch (c) { case 's' -> put(a, to, m.group()); case 'x' -> a.w(to, (int) Long.parseLong(m.group().replaceFirst("^0x", ""), 16)); case 'f', 'g', 'e' -> a.w(to, Float.floatToRawIntBits(Float.parseFloat(m.group()))); default -> a.w(to, (int) Long.parseLong(m.group())); }
        }
        return got;
    }

    // ---- numbers
    private void numbers() {
        single("sinf", Math::sin); single("acosf", Math::acos); single("asinf", Math::asin); single("atanf", Math::atan); single("tanf", Math::tan); single("floorf", Math::floor);
        f.put("fmod", a -> ret(a, d(a, 0) % d(a, 2))); f.put("pow", a -> ret(a, Math.pow(d(a, 0), d(a, 2)))); f.put("atan2", a -> ret(a, Math.atan2(d(a, 0), d(a, 2)))); f.put("_Sin", a -> ret(a, switch (a.r[2] & 3) { case 0 -> Math.sin(d(a, 0)); case 1 -> Math.cos(d(a, 0)); case 2 -> -Math.sin(d(a, 0)); default -> -Math.cos(d(a, 0)); }));
        f.put("modf", a -> { double x = d(a, 0), w = x < 0 ? Math.ceil(x) : Math.floor(x); a.l(a.r[2], Double.doubleToRawLongBits(w)); ret(a, x - w); });
        add("__aeabi_idiv", a -> a.r[1] == 0 ? 0 : a.r[0] / a.r[1]); add("__aeabi_uidiv", a -> a.r[1] == 0 ? 0 : Integer.divideUnsigned(a.r[0], a.r[1]));
        f.put("__aeabi_idivmod", a -> { int x = a.r[0], y = a.r[1]; a.r[0] = y == 0 ? 0 : x / y; a.r[1] = y == 0 ? x : x % y; }); f.put("__aeabi_uidivmod", a -> { int x = a.r[0], y = a.r[1]; a.r[0] = y == 0 ? 0 : Integer.divideUnsigned(x, y); a.r[1] = y == 0 ? x : Integer.remainderUnsigned(x, y); });
    }

    // ---- files; only for reading
    private final Map<Integer, ByteBuffer> open = new ConcurrentHashMap<>();
    private void files() {
        add("fopen64", a -> { String n = l.text(a.r[0]), how = l.text(a.r[1]); Path p = files.apply(n); if (!how.startsWith("r")) { int h = l.alloc(64); open.put(h, ByteBuffer.allocate(0)); return h; } if (p == null || !Files.isRegularFile(p)) { log.accept("file not opened: " + n + " (" + how + ")"); return 0; }
            ByteBuffer b; try (FileChannel c = FileChannel.open(p)) { b = c.map(FileChannel.MapMode.READ_ONLY, 0, c.size()); } catch (IOException e) { return 0; } int h = l.alloc(64); open.put(h, b); return h; });
        add("fclose", a -> { if (open.remove(a.r[0]) != null) l.free(a.r[0]); return 0; }); add("ferror", a -> 0); add("fflush", a -> 0); add("fwrite", a -> a.r[2]);
        add("feof", a -> { ByteBuffer b = open.get(a.r[0]); return b == null || b.hasRemaining() ? 0 : 1; }); add("ftell", a -> open.get(a.r[0]).position()); add("fgetc", a -> { ByteBuffer b = open.get(a.r[0]); return b.hasRemaining() ? b.get() & 255 : -1; });
        add("fread", a -> { ByteBuffer b = open.get(a.r[3]); if (b == null || a.r[1] == 0) return 0; int n = Math.min(b.remaining(), a.r[1] * a.r[2]); b.get(a.m, a.r[0], n); return n / a.r[1]; });
        add("fseek", a -> { ByteBuffer b = open.get(a.r[0]); long p = a.r[1] + (long) (a.r[2] == 1 ? b.position() : a.r[2] == 2 ? b.limit() : 0); if (p < 0 || p > b.limit()) return -1; b.position((int) p); return 0; });
    }

    // ---- threads
    private static final class Cond { long count; }
    private final Map<Integer, ReentrantLock> locks = new ConcurrentHashMap<>(); private final Map<Integer, Cond> conds = new ConcurrentHashMap<>(); private final Map<Integer, Thread> threads = new ConcurrentHashMap<>();
    private final AtomicInteger next = new AtomicInteger(1), keys = new AtomicInteger(1); private final ThreadLocal<Map<Integer, Integer>> own = ThreadLocal.withInitial(HashMap::new); private final ThreadLocal<Integer> self = ThreadLocal.withInitial(next::getAndIncrement);
    private ReentrantLock lock(int a) { return locks.computeIfAbsent(a, k -> new ReentrantLock()); }
    private Cond cond(int a) { return conds.computeIfAbsent(a, k -> new Cond()); }
    private int sleep(Arm a, long ms) throws InterruptedException {
        Cond c = cond(a.r[0]); ReentrantLock m = lock(a.r[1]); int held = m.getHoldCount(); boolean woken; long end = System.currentTimeMillis() + ms;
        synchronized (c) { long was = c.count; for (int i = 0; i < held; i++) m.unlock(); while (c.count == was && (ms < 0 || System.currentTimeMillis() < end)) { if (ms < 0) c.wait(); else c.wait(Math.max(1, end - System.currentTimeMillis())); } woken = c.count != was; }
        for (int i = 0; i < held; i++) m.lock(); return woken ? 0 : 260;                                 // ETIMEDOUT
    }
    private int wake(int a) { Cond c = cond(a); synchronized (c) { c.count++; c.notifyAll(); } return 0; }
    private void threads() {
        for (String s : new String[]{"pthread_attr_destroy", "pthread_attr_init", "pthread_attr_setschedparam", "pthread_cond_init", "pthread_mutex_init", "pthread_detach", "pthread_setname_np", "pthread_key_delete"}) add(s, a -> 0);
        add("pthread_cond_destroy", a -> { conds.remove(a.r[0]); return 0; }); add("pthread_mutex_destroy", a -> { locks.remove(a.r[0]); return 0; }); add("pthread_cond_signal", a -> wake(a.r[0])); add("pthread_cond_broadcast", a -> wake(a.r[0]));
        add("pthread_mutex_lock", a -> { lock(a.r[0]).lock(); return 0; }); add("pthread_mutex_unlock", a -> { ReentrantLock m = lock(a.r[0]); if (!m.isHeldByCurrentThread()) return 1; m.unlock(); return 0; });
        add("pthread_cond_wait", a -> sleep(a, -1)); add("pthread_cond_timedwait", a -> sleep(a, Math.max(0, a.w(a.r[2]) * 1000L + a.w(a.r[2] + 4) / 1000000 - System.currentTimeMillis())));
        add("pthread_self", a -> self.get()); add("pthread_key_create", a -> { a.w(a.r[0], keys.getAndIncrement()); return 0; }); add("pthread_getspecific", a -> own.get().getOrDefault(a.r[0], 0)); add("pthread_setspecific", a -> { own.get().put(a.r[0], a.r[1]); return 0; });
        add("pthread_create", a -> { int id = next.getAndIncrement(), code = a.r[2], arg = a.r[3]; Arm t = l.cpu(); Thread j = new Thread(null, () -> { self.set(id); try { t.call(code, arg); } catch (Throwable e) { failed.accept(e); } }, "3d-" + l.where(code), 1 << 26); j.setDaemon(true); threads.put(id, j); a.w(a.r[0], id); j.start(); return 0; });
        add("pthread_join", a -> { Thread t = threads.remove(a.r[0]); if (t != null) t.join(); return 0; }); add("sched_get_priority_max", a -> 63); add("sched_get_priority_min", a -> 1);
        // setjmp keeps the registers, longjmp puts them back; the stack of the library is in its own memory
        add("_setjmp", a -> { for (int i = 0; i < 8; i++) a.w(a.r[0] + 4 * i, a.r[4 + i]); a.w(a.r[0] + 32, a.r[13]); a.w(a.r[0] + 36, a.r[14]); return 0; }); f.put("__sigjmp_prolog", a -> { });
        f.put("siglongjmp", a -> { int b = a.r[0], x = a.r[1]; for (int i = 0; i < 8; i++) a.r[4 + i] = a.w(b + 4 * i); a.r[13] = a.w(b + 32); a.r[14] = a.w(b + 36); a.pc = a.r[14]; a.r[0] = x == 0 ? 1 : x; });
    }
    /** what happens when a thread of the library ends with an error */
    public volatile Consumer<Throwable> failed = Throwable::printStackTrace;

    // ---- the rest
    private int errno;
    private void system() {
        add("gettimeofday", a -> { long t = System.currentTimeMillis(); a.w(a.r[0], (int) (t / 1000)); a.w(a.r[0] + 4, (int) (t % 1000) * 1000); return 0; }); add("getenv", a -> 0); add("system", a -> { log.accept("command not run: " + (a.r[0] == 0 ? "" : l.text(a.r[0]))); return 0; });
        add("__get_errno_ptr", a -> errno == 0 ? errno = l.alloc(8) : errno); add("TraceEvent", a -> 0); add("gmtime", a -> { int t = l.alloc(48); l.clear(t, 48); return t; });
        f.put("abort", a -> { throw new IllegalStateException("the library gave up, called from " + l.where(a.r[14])); }); f.put("exit", f.get("abort"));
    }
}
