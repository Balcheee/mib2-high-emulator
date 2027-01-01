package emu;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;
import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

/**
 * Our own classes that take the place of a few of the car's (src/sim): the doors to the other programs of the unit and to the
 * 3D program. They can only be built together with the car's software, so this is done here, once for each firmware.
 */
final class StandIns {
    private static final Path SOURCES = Path.of("src/sim");

    /** @param jar the converted interface program; the result is kept beside it */
    static Path folderFor(Path jar) throws EmuException {
        try {
            List<Path> sources; try (Stream<Path> s = Files.walk(SOURCES)) { sources = s.filter(p -> p.toString().endsWith(".java")).sorted().toList(); }
            MessageDigest d = MessageDigest.getInstance("SHA-256"); for (Path p : sources) d.update(Files.readAllBytes(p));
            Path dir = jar.resolveSibling("stand-ins-" + HexFormat.of().formatHex(d.digest(), 0, 4)), done = dir.resolve("done"); if (Files.exists(done)) return dir;

            JavaCompiler javac = ToolProvider.getSystemJavaCompiler(); if (javac == null) throw new EmuException("This Java can run programs but not build them. Install a JDK (not a JRE) of version 21, 22 or 23.");
            Files.createDirectories(dir); ByteArrayOutputStream said = new ByteArrayOutputStream();
            List<String> a = new ArrayList<>(List.of("-nowarn", "-Xlint:none", "-XDstringConcat=inline", "-cp", jar + File.pathSeparator + System.getProperty("java.class.path"), "-d", dir.toString())); sources.forEach(p -> a.add(p.toString()));
            if (javac.run(null, said, said, a.toArray(new String[0])) != 0) { Files.write(dir.resolve("build.log"), said.toByteArray()); throw new EmuException("This firmware does not fit the emulator: its classes differ from the ones known here. Details: " + dir.resolve("build.log")); }
            Files.write(done, List.of("built"), StandardCharsets.UTF_8); return dir;
        } catch (IOException | NoSuchAlgorithmException e) { throw new EmuException("Could not build the stand-ins: " + e, e); }
    }
}
