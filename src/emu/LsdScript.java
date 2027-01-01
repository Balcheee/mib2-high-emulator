package emu;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/** Reads the unit's lsd.sh to learn how the car starts its HMI. The script is never run, and nothing is guessed: whatever this reader
 *  does not fully understand stops the start and names the line. The one exception is our own start guard, a separate small program: the
 *  Judge runs it, and its answer decides, as in the car. */
public final class LsdScript {
    /** runs a program of the unit and gives its exit code */
    interface Judge { int run(String program, String mode) throws IOException; }
    private final List<String> code = new ArrayList<>(), options = new ArrayList<>(); private final Map<String, String> props = new LinkedHashMap<>();
    public List<String> codeList() { return code; }
    public List<String> vmOptions() { return options; }
    public Map<String, String> properties() { return props; }

    private static final class Unknown extends Exception { Unknown(String m) { super(m); } }
    private static final Pattern SET = Pattern.compile("(?:export\\s+)?([A-Za-z_]\\w*)=(\"[^\"]*\"|[^\\s\"';&|<>()]*)"), CASE = Pattern.compile("case\\s+(\\S+)\\s+in"),
        LABEL = Pattern.compile("\\(?\\s*(\\*|\"?[\\w.-]+\"?(?:\\s*\\|\\s*\"?[\\w.-]+\"?)*)\\s*\\)\\s*(.*)"), START = Pattern.compile("on\\s+-p\\s+\\d+\\s+/ifs/jre/bin/j9\\s+(.*?)\\s*&?");
    private static final Pattern GUARD = Pattern.compile("/bin/sh (/[\\w./-]+) \"\\$RUN_MODE\"; \\[ \\$\\? = (\\d+) \\] && (.+)");
    private Judge judge; private Map<String, String> vars; private String subject; private boolean needLabel, taken, active, started;

    public static LsdScript read(Path file, Map<String, String> env) throws EmuException { return read(file, env, null); }
    static LsdScript read(Path file, Map<String, String> env, Judge judge) throws EmuException {
        List<String> lines; try { lines = Files.readAllLines(file); } catch (IOException e) { throw new EmuException("Cannot read the start script " + file); }
        LsdScript s = new LsdScript(); s.vars = new HashMap<>(env); s.judge = judge;
        for (int n = 1; n <= lines.size(); n++) try { s.line(lines.get(n - 1).strip()); } catch (Unknown e) { throw new EmuException(file.getFileName() + " line " + n + " is something the emulator does not know, so it will not guess (" + e.getMessage() + "): " + lines.get(n - 1).strip()); }
        if (s.subject != null) throw new EmuException(file.getFileName() + " has a case without esac"); if (!s.started) throw new EmuException(file.getFileName() + " never starts Java"); return s;
    }
    private void line(String l) throws Unknown {
        if (l.isEmpty() || l.startsWith("#")) return;
        if (subject != null) {
            if (l.equals("esac")) { subject = null; return; }
            if (needLabel) { Matcher m = LABEL.matcher(l); if (!m.matches()) throw new Unknown("expected a branch of the case"); boolean hit = false; for (String p : m.group(1).split("\\|")) { p = p.strip().replace("\"", ""); hit |= p.equals("*") || p.equals(subject); } active = hit && !taken; taken |= hit; needLabel = false; l = m.group(2); if (l.isEmpty()) return; }
            boolean end = l.endsWith(";;"); if (end) l = l.substring(0, l.length() - 2).strip();
            if (!active && (CASE.matcher(l).lookingAt() || l.contains("<<"))) throw new Unknown("too deeply nested"); if (active && !l.isEmpty()) statement(l); if (end) needLabel = true; return;
        }
        Matcher c = CASE.matcher(l); if (c.matches()) { subject = expand(c.group(1).replace("\"", "")); needLabel = true; taken = active = false; return; } statement(l);
    }
    private void statement(String l) throws Unknown {
        Matcher g = GUARD.matcher(l); if (g.matches()) { if (judge == null) throw new Unknown("a start guard, and nothing here can run it"); if (!SET.matcher(g.group(3)).matches()) throw new Unknown("only a value may follow the start guard"); try { if (judge.run(g.group(1), vars.getOrDefault("RUN_MODE", "")) == Integer.parseInt(g.group(2))) statement(g.group(3)); } catch (IOException e) { throw new Unknown(e.getMessage()); } return; }
        if (l.matches("echo(\\s+(\"[^\"`$]*\"|[\\w ./:-]*))?")) return; Matcher a = SET.matcher(l), s = START.matcher(l);
        if (a.matches()) { vars.put(a.group(1), expand(a.group(2).replace("\"", ""))); return; } if (!s.matches()) throw new Unknown("unknown command"); if (started) throw new Unknown("starts Java twice"); started = true; start(words(s.group(1)));
    }
    private String expand(String t) throws Unknown { StringBuilder b = new StringBuilder(); int i = 0; while (i < t.length()) { char c = t.charAt(i); if (c == '`' || c == '\\' || c == '\'') throw new Unknown("the sign " + c); if (c != '$') { b.append(c); i++; continue; } int[] e = {i}; b.append(variable(t, e)); i = e[0]; } return b.toString(); }
    /** the value of $NAME or ${NAME} at position i[0]; an unset one is empty, as in the shell */
    private String variable(String t, int[] i) throws Unknown { Matcher m = Pattern.compile("\\$(?:\\{([A-Za-z_]\\w*)\\}|([A-Za-z_]\\w*))").matcher(t); if (!m.find(i[0]) || m.start() != i[0]) throw new Unknown("this use of $"); i[0] = m.end(); return vars.getOrDefault(m.group(1) != null ? m.group(1) : m.group(2), ""); }
    /** split into words as the shell does: blanks inside quotes stay, values of unquoted variables are split again */
    private List<String> words(String t) throws Unknown {
        List<String> r = new ArrayList<>(); StringBuilder w = new StringBuilder(); boolean quoted = false, open = false; int i = 0;
        while (i < t.length()) { char c = t.charAt(i);
            if (c == '"') { quoted = !quoted; open = true; i++; } else if (c == '$') { int[] e = {i}; for (char x : variable(t, e).toCharArray()) if (!quoted && Character.isWhitespace(x)) { if (open) { r.add(w.toString()); w.setLength(0); open = false; } } else { w.append(x); open = true; } i = e[0]; }
            else if (!quoted && Character.isWhitespace(c)) { if (open) { r.add(w.toString()); w.setLength(0); open = false; } i++; } else if ("`\\'".indexOf(c) >= 0 || !quoted && ";&|<>()".indexOf(c) >= 0) throw new Unknown("the sign " + c); else { w.append(c); open = true; i++; } }
        if (quoted) throw new Unknown("a quote is not closed"); if (open) r.add(w.toString()); return r;
    }
    private void start(List<String> words) throws Unknown {
        List<String> front = new ArrayList<>(), back = new ArrayList<>(); boolean jxe = false;
        for (String t : words)
            if (t.startsWith("-Xbootclasspath/p:")) front.addAll(0, parts(t.substring(18))); else if (t.startsWith("-Xbootclasspath/a:")) back.addAll(parts(t.substring(18))); else if (t.startsWith("-Xbootclasspath:")) { code.clear(); code.addAll(parts(t.substring(16))); }
            else if (t.startsWith("-D")) { int i = t.indexOf('='); props.put(i < 0 ? t.substring(2) : t.substring(2, i), i < 0 ? "" : t.substring(i + 1)); }
            else if (t.startsWith("-jxe:")) { if (!t.equals("-jxe:/ifs/lsd.jxe")) throw new Unknown("another program file, " + t); jxe = true; } else if (t.startsWith("-X")) options.add(t); else throw new Unknown("the Java option " + t);
        if (!jxe) throw new Unknown("does not start lsd.jxe"); code.addAll(0, front); code.addAll(back);
    }
    private static List<String> parts(String s) { return Arrays.stream(s.split(":")).filter(x -> !x.isEmpty()).toList(); }
}
