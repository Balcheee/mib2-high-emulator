package emu;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.*;

/** Runs a small script of the unit (our start guard) in a real shell on this PC. Only the folders are moved into the unit copy; the car's
 *  own tools waitfor and sleep are stand-ins that stop when the emulator ends, as everything in the car stops when the power goes.
 *  -Demu.flash=DIR  what the car keeps on /mnt/persist from one start to the next (the unit copy itself is new at every start)
 *  -Demu.settle=N   seconds instead of the script's own sleep, to make a test shorter */
final class UnitShell {
    private static final Path GIT = Path.of(Objects.requireNonNullElse(System.getenv("ProgramFiles"), "C:/Program Files"), "Git", "usr", "bin");
    /** the only program the fence lets this class start */
    static final Path SHELL = GIT.resolve("sh.exe").toAbsolutePath().normalize();
    private UnitShell() { }

    static int run(String program, String mode) throws IOException {
        String flash = System.getProperty("emu.flash"); if (flash == null) throw new IOException("the start guard needs a folder for the car's flash, -Demu.flash=DIR");
        if (!Files.exists(SHELL)) throw new IOException("no shell found, " + SHELL);
        Path work = Path.of(UnitPaths.map("/ramdisk/guard")), tools = work.resolve("tools"), power = work.resolve("power"), script = work.resolve("script.sh"), from = Path.of(UnitPaths.map(program));
        Files.createDirectories(tools); Files.createDirectories(Path.of(flash)); Files.writeString(power, ""); power.toFile().deleteOnExit(); Files.deleteIfExists(script);
        String off = "[ -e '" + msys(power) + "' ] || { kill $PPID; exit 1; }; /usr/bin/sleep 0.1; n=$((n+1))\n", settle = System.getProperty("emu.settle", "$1");
        Files.writeString(tools.resolve("waitfor"), "#!/bin/sh\nn=0\nwhile [ ! -e \"$1\" ]; do [ $n -ge $(($2*10)) ] && exit 1\n" + off + "done\n"); Files.writeString(tools.resolve("sleep"), "#!/bin/sh\nn=0\nwhile [ $n -lt $((" + settle + "*10)) ]; do " + off + "done\n");
        if (Files.exists(from)) { String t = Files.readString(from, StandardCharsets.ISO_8859_1);
            t = Pattern.compile("(?m)^([A-Z]+)=(/[\\w./-]+)$").matcher(t).replaceAll(m -> Matcher.quoteReplacement(m.group(1) + "='" + msys(m.group(2).startsWith("/mnt/persist/") ? Path.of(flash, m.group(2).substring(13)) : Path.of(UnitPaths.map(m.group(2)))) + "'"));
            Files.writeString(script, t, StandardCharsets.ISO_8859_1); }
        ProcessBuilder b = new ProcessBuilder(SHELL.toString(), msys(script), mode).redirectErrorStream(true).redirectOutput(work.resolve("log.txt").toFile()); b.environment().merge("PATH", tools + ";" + GIT, (old, add) -> add + ";" + old);
        Process p = b.start(); try { if (!p.waitFor(20, TimeUnit.SECONDS)) { p.destroyForcibly(); throw new IOException("the start guard holds up the start"); } } catch (InterruptedException e) { throw new IOException(e); }
        Guard.note("start guard", program + " answered " + p.exitValue()); return p.exitValue();
    }
    private static String msys(Path p) { String s = p.toAbsolutePath().normalize().toString().replace('\\', '/'); return "/" + Character.toLowerCase(s.charAt(0)) + s.substring(2); }
}
