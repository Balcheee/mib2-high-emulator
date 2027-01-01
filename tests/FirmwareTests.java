package emu;

import java.nio.file.*;
import java.util.*;

/** Checks of the choice of the firmware and of what is prepared from it. */
final class FirmwareTests {
    static void all() throws Throwable { choice(); python(); question(); standIns(); }

    /** a made-up update that has what the emulator looks for */
    static Path update() throws Throwable {
        Path u = UnpackTests.makeUpdate(); UnpackTests.Disk d = new UnpackTests.Disk(1024);
        UnpackTests.put(u, "app", "app.img", d.image("eso", d.folder("hmi", d.folder("lsd", d.folder("lsd.sh", d.file("#!/bin/sh"))))));
        UnpackTests.system(u, UnpackTests.packed(UnpackTests.plain("fifs/lsd.jxe", "program"), 32768)); return u;
    }

    static void choice() throws Throwable {
        Path home = EmuTests.temp(), u = update(); Firmware f = new Firmware(home); EmuTests.eq(null, f.chosen()); EmuTests.eq(null, f.gone());
        Path unit = f.take(u, s -> { }); EmuTests.eq(home.resolve("firmware/MHI2_XX_TEST_K0001/unit"), unit); EmuTests.eq(null, f.chosen());      // it counts only after it was written down
        f.remember(unit); EmuTests.eq(unit.toAbsolutePath(), f.chosen()); EmuTests.eq(unit.toAbsolutePath(), new Firmware(home).chosen()); EmuTests.eq("MHI2_XX_TEST_K0001", Firmware.name(unit));
        // everything a person may point at
        for (Path p : List.of(u.resolve("metainfo2.txt"), u.resolve("MMX2"), unit, unit.getParent(), unit.resolve("ifs"))) EmuTests.eq(unit.toAbsolutePath(), f.take(p, s -> { }).toAbsolutePath());
        Path empty = EmuTests.temp(); EmuTests.fails(EmuException.class, "no firmware update", () -> f.take(empty, s -> { }));
        EmuTests.fails(EmuException.class, "interface program", () -> new Firmware(EmuTests.temp()).take(UnpackTests.makeUpdate(), s -> { }));      // an update for something else
        Files.delete(unit.resolve("ifs/lsd.jxe")); EmuTests.eq(null, f.chosen()); EmuTests.eq(unit.toAbsolutePath().toString(), f.gone());
        EmuTests.write(home.resolve("firmware.txt"), "\n"); EmuTests.eq(null, f.chosen()); EmuTests.write(home.resolve("firmware.txt"), "a\0b"); EmuTests.eq(null, f.chosen());
        EmuTests.eq("MIB2 High software", Firmware.name(Path.of("units/cars/ui")));
    }

    static void python() throws Throwable {
        EmuTests.fails(EmuException.class, "Python 3", () -> Converter.python(List.of(List.of("no-such-program"), List.of("cmd", "/c", "exit", "9009"))));
        EmuTests.ok(Converter.python(Converter.PYTHON).size() >= 1);
    }

    /** the window asks for the firmware, says what it is doing and hides the button meanwhile */
    static void question() throws Throwable {
        int[] asked = {0}; Console c = new Console(() -> null, () -> { }, () -> asked[0]++); EmuTests.onScreen(() -> { c.setSize(c.getPreferredSize()); EmuTests.layout(c); });
        javax.swing.JButton b = (javax.swing.JButton) EmuTests.named(c, "choose"), later = (javax.swing.JButton) EmuTests.named(c, "firmware"); EmuTests.ok(!b.isVisible());
        EmuTests.onScreen(() -> { c.notice("Choose the firmware.\nIt is only read.", true); EmuTests.ok(b.isVisible()); b.doClick(); later.doClick(); }); EmuTests.eq(2, asked[0]);
        EmuTests.onScreen(() -> { c.notice("Unpacking", false); EmuTests.ok(!b.isVisible()); EmuTests.ok(!later.isEnabled()); });
        EmuTests.eq(null, EmuTests.named(new Console(() -> null, () -> { }), "firmware"));                                          // a unit given by an option cannot be changed
    }

    static void standIns() throws Throwable {
        Path cache = EmuTests.temp(), real = Converter.jarFor(EmuTests.FW.resolve("ifs/lsd.jxe"), Path.of("out/conv")), jar = Files.copy(real, cache.resolve("hmi.jar")), dir = StandIns.folderFor(jar); String name = "de/esolutions/fw/dsi/AdapterActivator.class";
        EmuTests.ok(Files.exists(dir.resolve(name))); long t = Files.getLastModifiedTime(dir.resolve(name)).toMillis(); EmuTests.eq(dir, StandIns.folderFor(jar)); EmuTests.eq(t, Files.getLastModifiedTime(dir.resolve(name)).toMillis());
        Files.delete(dir.resolve("done")); Files.delete(dir.resolve(name)); EmuTests.eq(dir, StandIns.folderFor(jar)); EmuTests.ok(Files.exists(dir.resolve(name)));      // cut off while it was made
        Path other = Files.write(EmuTests.temp().resolve("hmi.jar"), new byte[0]); EmuTests.fails(EmuException.class, "does not fit", () -> StandIns.folderFor(other));
    }
}
