package emu.gles;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Translates a pair of shaders from GLSL ES to Java. Every vector is taken apart into single numbers, so that the
 * result is plain arithmetic. It knows the part of the language that the unit's shaders use: no loops, no functions.
 */
public final class Glsl {
    /** where a uniform, varying or attribute lies; samplers count on their own */
    public record Place(String type, int at, int count) { }
    public final Map<String, Place> uniforms = new LinkedHashMap<>(), samplers = new LinkedHashMap<>(), varyings = new LinkedHashMap<>(), attributes = new LinkedHashMap<>();
    public int uniformRoom, varyingRoom;
    private final StringBuilder out = new StringBuilder();
    private List<String> t;
    private int p, temps;
    private boolean fragment;
    private final Map<String, Val> names = new HashMap<>();

    /** a value: its type and the Java text of each number in it */
    private record Val(String type, String... c) { }

    /** @return the Java source of a class with this name */
    public String translate(String name, String vertex, String frag) {
        out.append("package emu.gles;\npublic final class ").append(name).append(" implements Shader {\n public void vertex(float[] U, float[] A, float[] O) {\n"); shader(vertex, false);
        out.append(" }\n public boolean fragment(float[] U, Texture[] T, float[] V, float X, float Y, float[] C, float[] F) {\n"); shader(frag, true); out.append("  return true;\n }\n}\n"); return out.toString();
    }

    private static IllegalArgumentException wrong(String s) { return new IllegalArgumentException("shader: " + s); }

    // ---- words
    private static final Pattern WORD = Pattern.compile("[A-Za-z_]\\w*|(?:\\d+\\.\\d*|\\.\\d+|\\d+)(?:[eE][-+]?\\d+)?|&&|\\|\\||[-+*/<>=!]=|[-+*/<>=!()\\[\\]{};,.?:]");
    private static List<String> words(String s) {
        StringBuilder b = new StringBuilder(); Deque<Boolean> on = new ArrayDeque<>(List.of(true));
        for (String l : s.replaceAll("(?s)/\\*.*?\\*/", " ").split("\n")) {
            l = l.replaceAll("//.*", "").strip(); Matcher m = Pattern.compile("#\\s*(\\w+)\\s*(.*)").matcher(l);
            if (!m.matches()) { if (!on.contains(false)) b.append(l).append('\n'); continue; }
            switch (m.group(1)) { case "ifdef" -> on.push(false); case "ifndef" -> on.push(true); case "else" -> on.push(!on.pop()); case "endif" -> on.pop(); default -> { } }      // nothing is defined
        }
        List<String> r = new ArrayList<>(); Matcher m = WORD.matcher(b); int end = 0; while (m.find()) { if (!b.substring(end, m.start()).isBlank()) throw wrong("unknown text " + b.substring(end, m.start())); r.add(m.group()); end = m.end(); } return r;
    }
    private String peek() { return p < t.size() ? t.get(p) : ""; }
    private boolean is(String s) { if (!peek().equals(s)) return false; p++; return true; }
    private void need(String s) { if (!is(s)) throw wrong("expected " + s + " but found " + peek() + " at word " + p); }

    private static int size(String type) { return switch (type) { case "float", "bool", "int" -> 1; case "vec2" -> 2; case "vec3" -> 3; case "vec4", "mat2" -> 4; case "mat3" -> 9; case "mat4" -> 16; default -> throw wrong("type " + type); }; }
    private static boolean type(String s) { return s.matches("float|bool|int|vec[234]|mat[234]"); }
    private void precision() { while (peek().matches("lowp|mediump|highp")) p++; }

    private void shader(String source, boolean frag) {
        t = words(source); p = 0; fragment = frag; names.clear();
        if (frag) { names.put("gl_FragCoord", new Val("vec4", "X", "Y", "0f", "1f")); names.put("gl_FragColor", room("C", 0, "vec4")); } else names.put("gl_Position", room("O", 0, "vec4"));
        while (p < t.size()) {
            String k = t.get(p++);
            switch (k) {
                case "precision" -> { while (!is(";")) p++; }
                case "uniform", "attribute", "varying" -> { precision(); String type = t.get(p++); do { String n = t.get(p++); int count = 1; if (is("[")) { count = Integer.parseInt(t.get(p++)); need("]"); } declare(k, type, n, count); } while (is(",")); need(";"); }
                case "void" -> { need("main"); need("("); is("void"); need(")"); block(); }
                default -> throw wrong("unknown declaration " + k);
            }
        }
    }
    private static Val room(String array, int at, String type) { String[] c = new String[size(type)]; for (int i = 0; i < c.length; i++) c[i] = array + "[" + (at + i) + "]"; return new Val(type, c); }
    private void declare(String kind, String type, String n, int count) {
        if (type.startsWith("sampler")) { Place q = samplers.computeIfAbsent(n, k -> new Place(type, samplers.size(), 1)); names.put(n, new Val(type, "" + q.at)); return; }
        Map<String, Place> m = kind.equals("uniform") ? uniforms : kind.equals("varying") ? varyings : attributes; Place q = m.get(n);
        if (q == null) { int at; if (m == uniforms) { at = uniformRoom; uniformRoom += size(type) * count; } else if (m == varyings) { at = varyingRoom; varyingRoom += size(type) * count; } else at = 4 * attributes.size(); m.put(n, q = new Place(type, at, count)); }
        String array = m == uniforms ? "U" : m == attributes ? "A" : fragment ? "V" : "O"; int at = q.at + (array.equals("O") ? 4 : 0);
        if (count == 1) names.put(n, room(array, at, type)); else for (int i = 0; i < count; i++) names.put(n + "[" + i + "]", room(array, at + i * size(type), type));
    }

    // ---- statements
    private void block() { need("{"); while (!is("}")) statement(); }
    private void statement() {
        String k = peek();
        if (k.equals("{")) { out.append("  {\n"); Map<String, Val> outer = new HashMap<>(names); block(); names.clear(); names.putAll(outer); out.append("  }\n"); return; }
        if (is(";")) return;
        if (is("precision")) { while (!is(";")) p++; return; }
        if (is("discard")) { need(";"); out.append("  if (true) return false;\n"); return; }
        if (is("return")) { need(";"); out.append(fragment ? "  if (true) return true;\n" : "  if (true) return;\n"); return; }
        if (is("if")) { need("("); Val v = expression(); need(")"); out.append("  if (").append(v.c[0]).append(") {\n"); statement(); out.append("  }\n"); if (is("else")) { out.append("  else {\n"); statement(); out.append("  }\n"); } return; }
        is("const"); precision();
        if (type(peek()) && !t.get(p + 1).equals("(")) {
            String type = t.get(p++);
            do { String n = t.get(p++); String[] c = new String[size(type)]; int id = temps++; for (int i = 0; i < c.length; i++) c[i] = "v" + id + "_" + i; Val init = is("=") ? as(type, expression()) : null; String java = type.equals("bool") ? "boolean " : "float "; for (int i = 0; i < c.length; i++) out.append("  ").append(java).append(c[i]).append(" = ").append(init != null ? init.c[i] : type.equals("bool") ? "false" : "0f").append(";\n"); names.put(n, new Val(type, c)); } while (is(",")); need(";"); return;
        }
        Val to = postfix(); String op = t.get(p++); if (!op.matches("[-+*/]?=")) throw wrong("unknown statement " + op); Val x = expression(); need(";");
        if (op.length() == 2) x = binary(op.substring(0, 1), to, x); x = keep(as(to.type, x)); for (int i = 0; i < to.c.length; i++) out.append("  ").append(to.c[i]).append(" = ").append(x.c[i]).append(";\n");
    }
    private static Val as(String type, Val v) { if (v.type.equals(type) || type.equals("float") && v.type.equals("int")) return new Val(type, v.c); throw wrong(v.type + " where " + type + " is needed"); }

    /** puts the numbers into variables of their own, so that they are computed once and before anything is changed */
    private Val keep(Val v) {
        if (v.type.startsWith("sampler")) return v; String[] c = new String[v.c.length];
        for (int i = 0; i < c.length; i++) { if (v.c[i].matches("-?[\\d.]+f|t\\d+|true|false")) { c[i] = v.c[i]; continue; } c[i] = "t" + temps++; out.append("  final ").append(v.type.equals("bool") ? "boolean " : "float ").append(c[i]).append(" = ").append(v.c[i]).append(";\n"); } return new Val(v.type, c);
    }

    // ---- expressions
    private Val expression() { Val a = or(); if (!is("?")) return a; Val x = keep(expression()); need(":"); Val y = keep(expression()); String[] c = new String[x.c.length]; for (int i = 0; i < c.length; i++) c[i] = "(" + a.c[0] + " ? " + x.c[i] + " : " + y.c[i] + ")"; return keep(new Val(x.type, c)); }
    private Val or() { Val a = and(); while (is("||")) { Val b = and(); a = new Val("bool", "(" + a.c[0] + " || " + b.c[0] + ")"); } return a; }
    private Val and() { Val a = compare(); while (is("&&")) { Val b = compare(); a = new Val("bool", "(" + a.c[0] + " && " + b.c[0] + ")"); } return a; }
    private Val compare() { Val a = sum(); if (peek().matches("[<>]=?|[=!]=")) { String o = t.get(p++); Val b = sum(); if (a.c.length != 1) throw wrong("vectors compared"); return new Val("bool", "(" + a.c[0] + " " + o + " " + b.c[0] + ")"); } return a; }
    private Val sum() { Val a = product(); while (peek().equals("+") || peek().equals("-")) { String o = t.get(p++); a = binary(o, a, product()); } return a; }
    private Val product() { Val a = unary(); while (peek().equals("*") || peek().equals("/")) { String o = t.get(p++); a = binary(o, a, unary()); } return a; }
    private Val unary() {
        if (is("-")) { Val a = unary(); String[] c = new String[a.c.length]; for (int i = 0; i < c.length; i++) c[i] = "(-" + a.c[i] + ")"; return keep(new Val(a.type, c)); }
        if (is("!")) return new Val("bool", "(!" + unary().c[0] + ")"); is("+"); return postfix();
    }
    private Val postfix() {
        String k = t.get(p++); Val v;
        if (k.equals("(")) { v = expression(); need(")"); } else if (Character.isDigit(k.charAt(0)) || k.charAt(0) == '.') v = new Val(k.matches("\\d+") ? "int" : "float", Float.parseFloat(k) + "f"); else if (k.equals("true") || k.equals("false")) v = new Val("bool", k);
        else if (is("(")) { List<Val> a = new ArrayList<>(); if (!is(")")) { do a.add(expression()); while (is(",")); need(")"); } v = type(k) ? make(k, a) : function(k, a); }
        else if (peek().equals("[") && names.containsKey(k + "[" + t.get(p + 1) + "]")) { v = names.get(k + "[" + t.get(p + 1) + "]"); p += 3; } else { v = names.get(k); if (v == null) throw wrong("unknown name " + k); }
        while (true) {
            if (is(".")) { String s = t.get(p++); String[] c = new String[s.length()]; for (int i = 0; i < c.length; i++) { int at = Math.max("xyzw".indexOf(s.charAt(i)), Math.max("rgba".indexOf(s.charAt(i)), "stpq".indexOf(s.charAt(i)))); if (at < 0 || at >= v.c.length) throw wrong("part " + s + " of " + v.type); c[i] = v.c[at]; } v = new Val(c.length == 1 ? "float" : "vec" + c.length, c); }
            else if (is("[")) { int i = Integer.parseInt(t.get(p++)); need("]"); if (v.type.startsWith("mat")) { int n = v.type.charAt(3) - '0'; v = new Val("vec" + n, Arrays.copyOfRange(v.c, i * n, i * n + n)); } else v = new Val("float", v.c[i]); }
            else return v;
        }
    }
    private Val make(String type, List<Val> a) {
        int n = size(type); String[] c = new String[n];
        if (a.size() == 1 && a.get(0).c.length == 1) { String x = keep(a.get(0)).c[0]; for (int i = 0; i < n; i++) c[i] = type.startsWith("mat") && i % (type.charAt(3) - '0' + 1) != 0 ? "0f" : x; return new Val(type, c); }
        if (a.size() == 1 && type.startsWith("mat") && a.get(0).type.startsWith("mat")) { int k = type.charAt(3) - '0', m = a.get(0).type.charAt(3) - '0'; for (int i = 0; i < k; i++) for (int j = 0; j < k; j++) c[i * k + j] = i < m && j < m ? a.get(0).c[i * m + j] : i == j ? "1f" : "0f"; return new Val(type, c); }
        int i = 0; for (Val v : a) for (String x : v.c) if (i < n) c[i++] = x; if (i < n) throw wrong("too little for " + type); return new Val(type, c);
    }
    private Val binary(String op, Val a, Val b) {
        boolean ma = a.type.startsWith("mat"), mb = b.type.startsWith("mat"); a = keep(a); b = keep(b);
        if (op.equals("*") && (ma || mb) && a.c.length > 1 && b.c.length > 1) {
            int n = (ma ? a : b).type.charAt(3) - '0', rows = ma ? n : 1, cols = mb ? n : 1; String[] c = new String[rows * cols];
            for (int j = 0; j < cols; j++) for (int i = 0; i < rows; i++) { StringBuilder s = new StringBuilder("("); for (int k = 0; k < n; k++) { String x = ma ? a.c[k * n + i] : a.c[k], y = mb ? b.c[j * n + k] : b.c[k]; if (x.equals("0.0f") || y.equals("0.0f") || x.equals("0f") || y.equals("0f")) continue; if (s.length() > 1) s.append(" + "); s.append(x).append(" * ").append(y); } c[j * rows + i] = s.length() == 1 ? "0f" : s.append(")").toString(); }
            return keep(new Val(ma && mb ? a.type : "vec" + n, c));
        }
        int n = Math.max(a.c.length, b.c.length); if (a.c.length != n && a.c.length != 1 || b.c.length != n && b.c.length != 1) throw wrong(a.type + " " + op + " " + b.type); String[] c = new String[n];
        for (int i = 0; i < n; i++) c[i] = "(" + a.c[a.c.length == 1 ? 0 : i] + " " + op + " " + b.c[b.c.length == 1 ? 0 : i] + ")"; return keep(new Val(a.c.length == n ? a.type.equals("int") ? b.type : a.type : b.type, c));
    }
    private static String dot(Val a, Val b) { StringBuilder s = new StringBuilder("("); for (int i = 0; i < a.c.length; i++) s.append(i == 0 ? "" : " + ").append(a.c[i]).append(" * ").append(b.c[i]); return s.append(")").toString(); }
    private Val each(String form, Val... a) { int n = 1; String type = "float"; for (Val v : a) if (v.c.length > n) { n = v.c.length; type = v.type; } String[] c = new String[n]; for (int i = 0; i < n; i++) { String s = form; for (int k = 0; k < a.length; k++) s = s.replace("#" + k, a[k].c[a[k].c.length == 1 ? 0 : i]); c[i] = s; } return keep(new Val(type, c)); }
    private Val function(String f, List<Val> l) {
        Val[] a = new Val[l.size()]; for (int i = 0; i < a.length; i++) a[i] = keep(l.get(i));
        switch (f) {
            case "texture2D", "textureCube" -> { out.append("  T[").append(a[0].c[0]).append(f.equals("texture2D") ? "].at(" : "].cube(").append(String.join(", ", a[1].c)).append(", F);\n"); return keep(new Val("vec4", "F[0]", "F[1]", "F[2]", "F[3]")); }
            case "dot" -> { return keep(new Val("float", dot(a[0], a[1]))); } case "length" -> { return keep(new Val("float", "(float) Math.sqrt(" + dot(a[0], a[0]) + ")")); }
            case "normalize" -> { Val n = keep(new Val("float", "(float) Math.sqrt(" + dot(a[0], a[0]) + ")")); return each("(#1 == 0f ? 0f : #0 / #1)", a[0], n); }
            case "reflect" -> { Val d = keep(new Val("float", "2f * " + dot(a[0], a[1]))); return each("(#0 - #2 * #1)", a[0], a[1], d); }
            case "cross" -> { String[] x = a[0].c, y = a[1].c; return keep(new Val("vec3", "(" + x[1] + "*" + y[2] + "-" + x[2] + "*" + y[1] + ")", "(" + x[2] + "*" + y[0] + "-" + x[0] + "*" + y[2] + ")", "(" + x[0] + "*" + y[1] + "-" + x[1] + "*" + y[0] + ")")); }
            case "max" -> { return each("Math.max(#0, #1)", a); } case "min" -> { return each("Math.min(#0, #1)", a); } case "clamp" -> { return each("Math.min(Math.max(#0, #1), #2)", a); } case "mix" -> { return each("(#0 * (1f - #2) + #1 * #2)", a); }
            case "pow" -> { return each("(float) Math.pow(Math.max(0f, #0), #1)", a); } case "abs" -> { return each("Math.abs(#0)", a); } case "sqrt" -> { return each("(float) Math.sqrt(#0)", a); } case "inversesqrt" -> { return each("(1f / (float) Math.sqrt(#0))", a); }
            case "sin" -> { return each("(float) Math.sin(#0)", a); } case "cos" -> { return each("(float) Math.cos(#0)", a); } case "exp" -> { return each("(float) Math.exp(#0)", a); } case "floor" -> { return each("(float) Math.floor(#0)", a); } case "fract" -> { return each("(#0 - (float) Math.floor(#0))", a); }
            case "step" -> { return each("(#1 < #0 ? 0f : 1f)", a); } case "smoothstep" -> { Val x = each("Math.min(Math.max((#2 - #0) / (#1 - #0), 0f), 1f)", a); return each("(#0 * #0 * (3f - 2f * #0))", x); } case "sign" -> { return each("Math.signum(#0)", a); } case "mod" -> { return each("(#0 - #1 * (float) Math.floor(#0 / #1))", a); }
            default -> throw wrong("unknown function " + f);
        }
    }
}
