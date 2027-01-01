package emu;

import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.*;

/** A private copy of the unit's files. The firmware folder is only ever read. */
public final class VirtualUnit implements AutoCloseable {
    record Entry(long size, long time, String sha) { }
    private final Path source, root; private final TreeMap<String, Entry> files; private final FileChannel lockFile; private final FileLock lock;

    private VirtualUnit(Path s, Path r, TreeMap<String, Entry> f, FileChannel c, FileLock l) { source = s; root = r; files = f; lockFile = c; lock = l; }
    public Path root() { return root; }

    public static VirtualUnit open(Path firmwareUnit, Path unitsDir, String name) throws EmuException {
        if (!Files.isDirectory(firmwareUnit)) throw new EmuException("Firmware folder not found: " + firmwareUnit);
        FileChannel c = null;
        try {
            Files.createDirectories(unitsDir); Path root = unitsDir.resolve(name).toAbsolutePath().normalize(), manifest = unitsDir.resolve(name + ".manifest");
            c = FileChannel.open(unitsDir.resolve(name + ".lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE); FileLock l; try { l = c.tryLock(); } catch (OverlappingFileLockException e) { l = null; }
            if (l == null) { c.close(); throw new EmuException("The emulator is already running with the unit copy \"" + name + "\". Close it first."); }
            // the copy is kept only if it was finished and the firmware folder still looks the same
            String from = "source\t" + firmwareUnit.toAbsolutePath().normalize(); Map<String, String> now = list(firmwareUnit); TreeMap<String, Entry> f = new TreeMap<>();
            try { List<String> m = Files.exists(manifest) ? Files.readAllLines(manifest) : List.of(); if (!m.isEmpty() && m.get(0).equals(from)) for (String s : m.subList(1, m.size())) { String[] p = s.split("\t"); f.put(p[0], new Entry(Long.parseLong(p[1]), Long.parseLong(p[2]), p[3])); } } catch (IOException | RuntimeException e) { f.clear(); }
            Map<String, String> then = new TreeMap<>(); f.forEach((k, v) -> then.put(k, v.size + "/" + v.time));
            if (!then.equals(now) || !Files.isDirectory(root)) {
                f.clear(); ConcurrentSkipListMap<String, Entry> done = new ConcurrentSkipListMap<>(); for (String k : now.keySet()) { Path d = root.resolve(k).getParent(); if (Files.exists(d) && !Files.isDirectory(d)) remove(d); Files.createDirectories(d); }
                try { now.keySet().parallelStream().forEach(k -> { try { done.put(k, copy(firmwareUnit.resolve(k), root.resolve(k))); } catch (IOException e) { throw new UncheckedIOException(e); } }); } catch (UncheckedIOException e) { throw e.getCause(); }
                f.putAll(done); List<String> out = new ArrayList<>(List.of(from)); f.forEach((k, v) -> out.add(k + "\t" + v.size + "\t" + v.time + "\t" + v.sha)); Path tmp = unitsDir.resolve(name + ".manifest.tmp"); Files.write(tmp, out); Files.move(tmp, manifest, StandardCopyOption.REPLACE_EXISTING);
            }
            return new VirtualUnit(firmwareUnit, root, f, c, l);
        } catch (IOException e) { if (c != null) try { c.close(); } catch (IOException x) { } throw new EmuException("Could not prepare the unit copy: " + e, e); }
    }
    private static String key(Path base, Path p) { return base.relativize(p).toString().replace('\\', '/'); }
    private static Map<String, String> list(Path dir) throws IOException { Map<String, String> r = new TreeMap<>(); Files.walkFileTree(dir, new SimpleFileVisitor<>() { @Override public FileVisitResult visitFile(Path p, BasicFileAttributes a) { r.put(key(dir, p), a.size() + "/" + a.lastModifiedTime().toMillis()); return FileVisitResult.CONTINUE; } }); return r; }
    private static void remove(Path p) throws IOException { if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) { List<Path> in; try (Stream<Path> s = Files.list(p)) { in = s.toList(); } for (Path x : in) remove(x); } p.toFile().setWritable(true); Files.deleteIfExists(p); }
    private static Entry copy(Path from, Path to) throws IOException {
        if (Files.exists(to, LinkOption.NOFOLLOW_LINKS)) remove(to); MessageDigest d = sha(); try (InputStream i = new DigestInputStream(Files.newInputStream(from), d); OutputStream o = Files.newOutputStream(to)) { i.transferTo(o); }
        Files.setLastModifiedTime(to, Files.getLastModifiedTime(from)); return new Entry(Files.size(to), Files.getLastModifiedTime(from).toMillis(), HexFormat.of().formatHex(d.digest()));
    }
    private static MessageDigest sha() throws IOException { try { return MessageDigest.getInstance("SHA-256"); } catch (NoSuchAlgorithmException e) { throw new IOException(e); } }
    private static String shaOf(Path p) throws IOException { MessageDigest d = sha(); try (InputStream i = new DigestInputStream(Files.newInputStream(p), d)) { i.transferTo(OutputStream.nullOutputStream()); } return HexFormat.of().formatHex(d.digest()); }

    /** Put back every changed or deleted file and remove extra ones, judged by content; returns how many were touched. */
    public int reset() throws EmuException {
        try {
            List<Path> all; try (Stream<Path> s = Files.walk(root)) { all = s.toList(); } int n = 0;
            for (int i = all.size() - 1; i > 0; i--) { Path p = all.get(i); if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) continue; boolean dir = Files.isDirectory(p); if (dir ? !Files.isDirectory(source.resolve(root.relativize(p).toString())) : !files.containsKey(key(root, p))) { remove(p); if (!dir) n++; } }
            List<String> bad; try { bad = files.entrySet().parallelStream().filter(e -> { Path p = root.resolve(e.getKey()); try { return !Files.isRegularFile(p) || Files.size(p) != e.getValue().size || !shaOf(p).equals(e.getValue().sha); } catch (IOException x) { throw new UncheckedIOException(x); } }).map(Map.Entry::getKey).toList(); } catch (UncheckedIOException e) { throw e.getCause(); }
            for (String k : bad) { Path p = root.resolve(k); Files.createDirectories(p.getParent()); if (!copy(source.resolve(k), p).sha.equals(files.get(k).sha)) throw new EmuException("The firmware file " + k + " changed while the emulator was starting. Start it again."); n++; } return n;
        } catch (IOException e) { throw new EmuException("Could not reset the unit copy: " + e, e); }
    }
    @Override public void close() { try { lock.release(); lockFile.close(); } catch (IOException e) { } }
}
