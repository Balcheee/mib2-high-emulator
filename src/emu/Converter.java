package emu;

import java.io.IOException;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Audi's lsd.jxe is stored in IBM's own class format; convert.py turns it into normal classes. Results are kept by checksum. */
public final class Converter {
    /** how Python may be called on this PC; Windows has a "python" that only opens its shop */
    static final List<List<String>> PYTHON = List.of(List.of("python"), List.of("py", "-3"), List.of("python3"));

    public static Path jarFor(Path jxe, Path cache) throws EmuException {
        try {
            MessageDigest d = MessageDigest.getInstance("SHA-256"); d.update(Files.readAllBytes(jxe)); for (String c : new String[]{"convert.py", "j9img.py"}) d.update(Files.readAllBytes(Path.of(c)));      // a changed converter makes a new result
            String sha = HexFormat.of().formatHex(d.digest()); Path dir = cache.resolve(sha.substring(0, 16)), jar = dir.resolve("hmi.jar"), ok = dir.resolve("done");
            if (Files.exists(ok) && Files.exists(jar)) return jar; Files.createDirectories(dir);
            List<String> c = new ArrayList<>(python(PYTHON)); c.addAll(List.of("-B", "convert.py", jxe.toString(), dir.toString()));
            Process p = new ProcessBuilder(c).redirectErrorStream(true).redirectOutput(dir.resolve("convert.log").toFile()).start();
            if (p.waitFor() != 0 || !Files.exists(jar)) throw new EmuException("Converting " + jxe.getFileName() + " failed, see " + dir.resolve("convert.log")); Files.writeString(ok, sha); return jar;
        } catch (IOException | InterruptedException | NoSuchAlgorithmException e) { throw new EmuException("Could not convert " + jxe + ": " + e, e); }
    }

    /** the first of these commands that really is Python 3.8 or newer */
    static List<String> python(List<List<String>> commands) throws EmuException {
        for (List<String> c : commands) {
            List<String> ask = new ArrayList<>(c); ask.addAll(List.of("-c", "import sys; sys.exit(0 if sys.version_info >= (3, 8) else 1)"));
            try { Process p = new ProcessBuilder(ask).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start(); if (p.waitFor(20, TimeUnit.SECONDS) && p.exitValue() == 0) return c; p.destroyForcibly(); }
            catch (IOException e) { /* not on this PC */ } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
        }
        throw new EmuException("Python 3 was not found. Install it from python.org with \"Add python.exe to PATH\" and start the emulator again.");
    }
}
