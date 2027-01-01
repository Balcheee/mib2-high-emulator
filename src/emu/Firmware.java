package emu;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

/** Which firmware the emulator starts. The choice is kept in firmware.txt, unpacked updates are in the folder firmware. */
final class Firmware {
    static final Firmware HERE = new Firmware(Path.of(""));
    private final Path home, note;

    Firmware(Path home) { this.home = home; note = home.resolve("firmware.txt"); }

    /** the unit folder to start from; null if none was chosen yet or it is no longer there */
    Path chosen() {
        String option = System.getProperty("emu.firmware"); if (option != null) return Path.of(option);
        String s = noted(); try { return s == null || !isUnit(Path.of(s)) ? null : Path.of(s); } catch (InvalidPathException e) { return null; }
    }

    /** the folder that was chosen once, but cannot be used any more; null if there is none */
    String gone() { return chosen() == null ? noted() : null; }

    private String noted() { try { String s = Files.readString(note).strip(); return s.isEmpty() ? null : s; } catch (IOException e) { return null; } }

    void remember(Path unit) throws EmuException {
        try { Files.writeString(note, unit.toAbsolutePath().normalize() + System.lineSeparator()); } catch (IOException e) { throw new EmuException("Could not write " + note.toAbsolutePath() + ": " + e, e); }
    }

    /**
     * @param picked what the user pointed at: a firmware update, which is unpacked then, or a folder that is unpacked already
     * @return the unit folder
     */
    Path take(Path picked, Consumer<String> says) throws EmuException {
        Path p = Files.isRegularFile(picked) ? picked.toAbsolutePath().getParent() : picked, above = p.toAbsolutePath().getParent();
        for (Path x : above == null ? List.of(p, p.resolve("unit")) : List.of(p, p.resolve("unit"), above)) if (isUnit(x)) return x;
        Path unit = Unpack.run(p, home.resolve("firmware"), null, says);
        if (!isUnit(unit)) throw new EmuException("This update does not contain the interface program (lsd.jxe) where MIB2 High has it, so the emulator cannot start it: " + p);
        return unit;
    }

    static boolean isUnit(Path p) { return Files.isRegularFile(p.resolve("ifs/lsd.jxe")) && Files.isRegularFile(p.resolve("mnt/app/eso/hmi/lsd/lsd.sh")); }

    /** the name of the release, which is the name of the folder around the unit folder */
    static String name(Path unit) {
        Path above = unit.toAbsolutePath().normalize().getParent(); String n = above == null || above.getFileName() == null ? "" : above.getFileName().toString(); return n.startsWith("MHI2") ? n : "MIB2 High software";
    }
}
