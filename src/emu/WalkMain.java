package emu;

import java.nio.file.*;
import java.util.*;

/** WalkMain AREA seconds outFile : walks one area of the stock MMI in a process of its own. When something is left over, it is written to
 *  outFile.left, and the next call goes on with it after a fresh start. */
public final class WalkMain {
    public static void main(String[] a) throws Throwable {
        String area = a[0]; int seconds = Integer.parseInt(a[1]); Path out = Path.of(a[2]), rest = Path.of(a[2] + ".left"); List<String> old = Files.exists(rest) ? Files.readAllLines(rest) : List.of(), before = old.isEmpty() ? List.of() : Files.readAllLines(out); if (!before.isEmpty()) before = before.subList(1, before.size());
        Files.write(out, with("NOT FINISHED: still walking", before)); Starter s = null;
        try {
            s = Starter.start(new Starter.Options(Firmware.HERE.chosen(), "walk-" + area.replace('+', '_'), Path.of(System.getProperty("emu.walkcar", "car/a6-2016.car")), 30)); while (s.state() == Starter.State.STARTING) Thread.sleep(100);
            if (s.state() != Starter.State.RUNNING) { Files.write(out, with("NOT FINISHED: the MMI did not start, it waits for " + s.waitingFor(), before)); System.exit(0); }      // what was left stays left
            Thread.sleep(1500); SortedSet<String> about = new TreeSet<>(); for (String x : s.happenedAfter(0)) about.add("# at start-up: " + x); for (String x : Guard.details().keySet()) if (x.startsWith("assumed: ")) about.add("# " + x);
            Walk.Round r = Walk.round(new Walk.Live(s), Path.of("walk/leave-out.txt"), area, seconds, old, before); System.out.println("[emu] unanswered " + s.unanswered());
            List<String> l = new ArrayList<>(r.lines()); for (String j : s.jobsWithoutAnswer()) about.add("# no answer from the car for " + j); for (String x : about) if (!l.contains(x)) l.add(x);
            Files.write(out, with(r.head(), l)); if (r.left().isEmpty()) Files.deleteIfExists(rest); else Files.write(rest, r.left());
        } catch (Throwable t) { t.printStackTrace(); Files.write(out, with("NOT FINISHED: " + t, before)); Files.deleteIfExists(rest); }
        System.exit(0);
    }
    private static List<String> with(String head, List<String> l) { List<String> r = new ArrayList<>(); r.add(head); r.addAll(l); return r; }
}
