package emu.gles;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

/** Makes Java classes out of shaders and keeps them for the next start. */
public final class Shaders {
    /** a shader that can run, and where its uniforms, varyings and attributes are */
    public record Made(Shader shader, Glsl names) { }
    private final Path cache;

    public Shaders(Path cache) { this.cache = cache; }

    public Made make(String vertex, String fragment) {
        Glsl g = new Glsl(); String java = g.translate("SHADER", vertex, fragment);
        try {
            String n = "S" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(java.getBytes(StandardCharsets.UTF_8)), 0, 8); Path made = cache.resolve(n + ".class");
            if (!Files.exists(made)) build(n, java.replace("SHADER", n), made); byte[] b = Files.readAllBytes(made);
            Class<?> c = new ClassLoader(Shader.class.getClassLoader()) { Class<?> of() { return defineClass("emu.gles." + n, b, 0, b.length); } }.of(); return new Made((Shader) c.getDeclaredConstructor().newInstance(), g);
        } catch (IOException | NoSuchAlgorithmException | ReflectiveOperationException e) { throw new IllegalStateException("a shader could not be prepared: " + e, e); }
    }

    private void build(String n, String code, Path made) throws IOException {
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler(); if (javac == null) throw new IOException("this Java has no compiler, a JDK is needed");
        Files.createDirectories(cache); Path dir = Files.createTempDirectory(cache, "new"), source = dir.resolve(n + ".java"); Files.writeString(source, code); ByteArrayOutputStream said = new ByteArrayOutputStream();
        if (javac.run(null, said, said, "-nowarn", "-g:none", "-proc:none", "-cp", System.getProperty("java.class.path"), "-d", dir.toString(), source.toString()) != 0) throw new IOException("the translated shader " + source + " is wrong: " + said);
        Files.move(dir.resolve("emu/gles/" + n + ".class"), made, java.nio.file.StandardCopyOption.REPLACE_EXISTING); for (Path p : new Path[]{source, dir.resolve("emu/gles"), dir.resolve("emu"), dir}) Files.delete(p);
    }
}
