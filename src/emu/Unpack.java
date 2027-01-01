package emu;

import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Makes the folder the emulator starts from out of a firmware update for MIB2 High:
 *
 *   java -cp bin emu.Unpack UPDATEFOLDER [OUTFOLDER] [HARDWARE]
 *
 * UPDATEFOLDER is the unpacked update, with metainfo2.txt and MMX2 in it. It is only read. The result is
 * OUTFOLDER/RELEASE/unit: the system image (mifs-stage2.img) at the top and the disk (app.img) in mnt/app, as on the
 * unit. links.txt beside it names the links, which are not made because Windows has none for everybody.
 */
public final class Unpack {
    private static final List<String> MODULES = List.of("mifs-stage2", "app");
    private final Path update, to;
    private final Consumer<String> says;
    private final Map<String, Map<String, String>> meta;

    /** One image of the update: its description in metainfo2.txt and the file. */
    private record Image(Map<String, String> about, Path file) { String name() { return file.getFileName().toString(); } }

    public static void main(String[] a) {
        if (a.length == 0) { System.out.println("Unpack UPDATEFOLDER [OUTFOLDER] [HARDWARE]"); System.exit(2); }
        try { System.out.println("Ready: " + run(Path.of(a[0]), Path.of(a.length > 1 ? a[1] : "firmware"), a.length > 2 ? a[2] : null, System.out::println)); }
        catch (EmuException | InvalidPathException e) { System.out.println("Stopped: " + e.getMessage()); System.exit(1); }
    }

    /**
     * @param hardware the folder name of the hardware version below MMX2/app, for example "70"; null takes the highest
     * @return the finished unit folder; if it is already there, it stays as it is
     */
    public static Path run(Path update, Path to, String hardware, Consumer<String> says) throws EmuException {
        try { return new Unpack(find(update), to, says).run(hardware); }
        catch (IOException e) { throw new EmuException(e instanceof FileSystemException ? "Could not read or write " + e.getMessage() : e.getMessage(), e); }
    }

    private Unpack(Path update, Path to, Consumer<String> says) throws IOException { this.update = update; this.to = to; this.says = says; meta = parse(update.resolve("metainfo2.txt")); }

    /** The folder itself, the one above it (if MMX2 was chosen) or one inside it. */
    private static Path find(Path p) throws EmuException, IOException {
        if (!Files.isDirectory(p)) throw new EmuException("The folder was not found: " + p);
        List<Path> places = new ArrayList<>(List.of(p)); Path above = p.toAbsolutePath().normalize().getParent(); if (above != null && Files.isDirectory(p.resolve("app"))) places.add(above);
        try (Stream<Path> s = Files.list(p)) { s.filter(Files::isDirectory).sorted().forEach(places::add); }
        for (Path x : places) if (Files.isRegularFile(x.resolve("metainfo2.txt")) && Files.isDirectory(x.resolve("MMX2"))) return x;
        throw new EmuException("There is no firmware update for MIB2 High in " + p + ". Choose the unpacked folder with metainfo2.txt and MMX2 in it.");
    }

    /** sections in square brackets, in them lines like Name = "value" */
    private static Map<String, Map<String, String>> parse(Path file) throws IOException {
        Map<String, Map<String, String>> all = new HashMap<>(); Map<String, String> now = new HashMap<>();
        for (String line : Files.readAllLines(file, StandardCharsets.ISO_8859_1)) {
            String l = line.strip(); int eq = l.indexOf('=');
            if (l.startsWith("[") && l.endsWith("]")) all.put(l.substring(1, l.length() - 1).replace('\\', '/'), now = new HashMap<>());
            else if (eq > 0 && !l.startsWith("#")) now.put(l.substring(0, eq).strip(), l.substring(eq + 1).strip().replaceAll("^\"|\"$", ""));
        }
        return all;
    }

    private Path run(String hardware) throws EmuException, IOException {
        String release = meta.getOrDefault("common", Map.of()).getOrDefault("release", "");
        if (!release.matches("[A-Za-z0-9][A-Za-z0-9+_.-]*")) throw new EmuException("metainfo2.txt names no usable release: \"" + release + "\"");
        Path done = to.resolve(release), unit = done.resolve("unit"), part = to.resolve(release + ".part");
        if (Files.isDirectory(unit)) { says.accept(release + " is already unpacked."); return unit; }
        if (Files.exists(done)) throw new EmuException(done + " exists, but has no unit folder in it. Move it away first.");

        List<Image> images = images(hardware); says.accept("Firmware " + release);
        for (Image i : images) { says.accept("Checking " + i.name()); check(i); }
        long need = 0; for (Image i : images) need += 2 * Files.size(i.file());
        Files.createDirectories(to); if (Files.getFileStore(to).getUsableSpace() < need) throw new EmuException("Not enough free space in " + to.toAbsolutePath() + ": about " + (need >> 20) + " MB are needed.");

        delete(part); Writer w = new Writer(part.resolve("unit"));
        for (Image i : images) { says.accept("Unpacking " + i.name()); boolean disk = i.name().startsWith("app"); try (Tree t = disk ? Qnx6.open(i.file()) : BootImage.open(i.file())) { w.add(t, disk ? "mnt/app/" : ""); } }
        Files.write(part.resolve("links.txt"), w.links); Files.move(part, done);      // only a complete folder gets the right name
        says.accept(w.files + " files, " + w.links.size() + " links"); return unit;
    }

    /** the images for one hardware version, as metainfo2.txt describes them */
    private List<Image> images(String hardware) throws EmuException {
        TreeSet<String> versions = new TreeSet<>(Comparator.comparingInt(String::length).thenComparing(Comparator.naturalOrder()));
        for (String s : meta.keySet()) if (s.matches("MMX2/app/[0-9]+/default/application") && meta.get(s).containsKey("FileName") && meta.containsKey(s.replace("/app/", "/" + MODULES.get(0) + "/"))) versions.add(s.split("/")[2]);
        if (versions.isEmpty()) throw new EmuException("metainfo2.txt describes no software for MIB2 High (MMX2/app and MMX2/mifs-stage2).");
        String hw = hardware == null ? versions.last() : hardware; if (!versions.contains(hw)) throw new EmuException("This update has no hardware version " + hw + ", only " + String.join(", ", versions) + ".");
        List<Image> r = new ArrayList<>();
        for (String m : MODULES) {
            Map<String, String> about = meta.get("MMX2/" + m + "/" + hw + "/default/application"); String name = about.getOrDefault("FileName", "");
            if (!name.matches("[A-Za-z0-9][A-Za-z0-9_.-]*")) throw new EmuException("metainfo2.txt names no usable file for " + m + ".");
            r.add(new Image(about, update.resolve("MMX2").resolve(m).resolve(hw).resolve("default").resolve(name)));
        }
        return r;
    }

    /** size and checksums as metainfo2.txt has them: one for each part of the file */
    private static void check(Image i) throws EmuException, IOException {
        if (!Files.isRegularFile(i.file())) throw new EmuException(i.name() + " is missing: " + i.file());
        long size = Files.size(i.file()), want = number(i, "FileSize", size); if (size != want) throw new EmuException(i.name() + " is not complete: it has " + size + " bytes instead of " + want + ".");
        int step = (int) Math.min(1 << 26, number(i, "CheckSumSize", 0)); if (step <= 0) return;      // this update has no checksums
        byte[] b = new byte[step]; MessageDigest d; try { d = MessageDigest.getInstance("SHA-1"); } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
        try (RandomAccessFile f = new RandomAccessFile(i.file().toFile(), "r")) {
            for (long at = 0, k = 0; at < size; at += step, k++) {
                int n = (int) Math.min(step, size - at); f.readFully(b, 0, n); d.update(b, 0, n); String sum = HexFormat.of().formatHex(d.digest()), right = i.about().get(k == 0 ? "CheckSum" : "CheckSum" + k);
                if (right == null || !right.equalsIgnoreCase(sum)) throw new EmuException(i.name() + " is damaged (at " + (at >> 20) + " MB). Copy or unpack the update again.");
            }
        }
    }

    private static long number(Image i, String key, long other) throws EmuException {
        String s = i.about().get(key); if (s == null) return other;
        try { return Long.parseLong(s); } catch (NumberFormatException e) { throw new EmuException("metainfo2.txt has a wrong " + key + " for " + i.name() + ": " + s); }
    }

    private static void delete(Path p) throws IOException {
        if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) return;
        List<Path> all; try (Stream<Path> s = Files.walk(p)) { all = s.sorted(Comparator.reverseOrder()).collect(Collectors.toList()); }
        for (Path x : all) Files.delete(x);
    }

    /** Writes the trees into one folder. Every name is checked before it is used. */
    private static final class Writer {
        private final Path root; private final Map<String, String> names = new HashMap<>(); final List<String> links = new ArrayList<>(); int files;
        Writer(Path root) throws IOException { this.root = root; Files.createDirectories(root); }

        void add(Tree t, String below) throws IOException {
            t.each((path, kind, size, data) -> {
                String full = below + path; Path p = root; StringBuilder s = new StringBuilder();
                for (String n : full.split("/", -1)) { usable(n, full); p = p.resolve(n); s.append('/').append(n); once(s.toString()); }
                if (kind == Tree.LINK) { links.add("/" + full + " -> " + new String(data.readAllBytes(), StandardCharsets.UTF_8)); return; }
                if (kind == Tree.FOLDER) { Files.createDirectories(p); return; }
                Files.createDirectories(p.getParent()); long n = Files.copy(data, p); files++; if (n != size) throw new IOException("The image is damaged: /" + full + " is cut off.");
            });
            Collections.sort(links);
        }

        private static void usable(String n, String full) throws IOException {
            if (n.isEmpty() || n.endsWith(".") || n.endsWith(" ") || n.matches(".*[\\\\:*?\"<>|\\x00-\\x1f].*") || n.matches("(?i)(con|prn|aux|nul|com[0-9]|lpt[0-9])(\\..*)?")) throw new IOException("The update has a name in it that cannot be used here: " + full);
        }

        /** Windows does not tell upper and lower case apart, the unit does */
        private void once(String s) throws IOException {
            String before = names.putIfAbsent(s.toLowerCase(Locale.ROOT), s); if (before != null && !before.equals(s)) throw new IOException("The update has two names that are the same on Windows: " + before.substring(1) + " and " + s.substring(1));
        }
    }
}
