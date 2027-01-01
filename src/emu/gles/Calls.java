package emu.gles;

import emu.arm.Arm;
import emu.arm.Library;
import java.util.Arrays;
import java.util.Map;
import java.util.function.Supplier;

/** The names under which the library calls OpenGL, and how its numbers are passed. */
public final class Calls {
    private static float f(int x) { return Float.intBitsToFloat(x); }
    private static int s(Arm a, int i) { return a.w(a.r[13] + 4 * i); }
    private interface Act { void of(Arm a); }
    private static void add(Map<String, Arm.Host> m, Gles g, String n, Act x) { m.put(n, a -> { synchronized (g) { x.of(a); } }); }

    public static void into(Map<String, Arm.Host> m, Gles g, Supplier<Library> lib) {
        for (String n : "Buffers Textures Framebuffers Renderbuffers".split(" ")) { int kind = switch (n) { case "Buffers" -> 0; case "Textures" -> 1; case "Framebuffers" -> 2; default -> 3; }; add(m, g, "glGen" + n, a -> { for (int i = 0; i < a.r[0]; i++) a.w(a.r[1] + 4 * i, g.name()); }); add(m, g, "glDelete" + n, a -> { for (int i = 0; i < a.r[0]; i++) g.delete(kind, a.w(a.r[1] + 4 * i)); }); }
        add(m, g, "glCreateShader", a -> a.r[0] = g.name()); add(m, g, "glCreateProgram", a -> a.r[0] = g.createProgram()); add(m, g, "glDeleteProgram", a -> g.delete(4, a.r[0])); add(m, g, "glAttachShader", a -> g.attach(a.r[0], a.r[1])); add(m, g, "glLinkProgram", a -> g.link(a.r[0])); add(m, g, "glUseProgram", a -> g.use(a.r[0]));
        add(m, g, "glShaderSource", a -> { StringBuilder b = new StringBuilder(); for (int i = 0; i < a.r[1]; i++) b.append(lib.get().text(a.w(a.r[2] + 4 * i))); g.shaderSource(a.r[0], b.toString()); });
        add(m, g, "glGetShaderiv", a -> a.w(a.r[2], a.r[1] == 0x8b84 ? 0 : 1)); add(m, g, "glGetProgramiv", a -> a.w(a.r[2], a.r[1] == 0x8b84 ? 0 : 1)); add(m, g, "glBindAttribLocation", a -> g.bindAttribute(a.r[0], a.r[1], lib.get().text(a.r[2]))); add(m, g, "glGetUniformLocation", a -> a.r[0] = g.uniformLocation(a.r[0], lib.get().text(a.r[1])));
        add(m, g, "glUniform1i", a -> g.uniform(a.r[0], a.r[1])); add(m, g, "glUniform1f", a -> g.uniform(a.r[0], f(a.r[1]))); add(m, g, "glUniform2f", a -> g.uniform(a.r[0], f(a.r[1]), f(a.r[2]))); add(m, g, "glUniform3f", a -> g.uniform(a.r[0], f(a.r[1]), f(a.r[2]), f(a.r[3]))); add(m, g, "glUniform4f", a -> g.uniform(a.r[0], f(a.r[1]), f(a.r[2]), f(a.r[3]), f(s(a, 0))));
        for (int k = 1; k <= 4; k++) { int n = k; add(m, g, "glUniform" + n + "fv", a -> g.uniform(a.r[0], floats(a, a.r[2], n * a.r[1]))); add(m, g, "glUniformMatrix" + n + "fv", a -> g.uniform(a.r[0], floats(a, a.r[3], n * n * a.r[1]))); }
        add(m, g, "glBindBuffer", a -> g.bindBuffer(a.r[0], a.r[1])); add(m, g, "glBufferData", a -> g.bufferData(a.r[0], a.r[2] == 0 ? new byte[a.r[1]] : Arrays.copyOfRange(a.m, a.r[2], a.r[2] + a.r[1]))); add(m, g, "glVertexAttribPointer", a -> g.attribute(a.r[0], a.r[1], a.r[2], a.r[3] != 0, s(a, 0), s(a, 1))); add(m, g, "glEnableVertexAttribArray", a -> g.attribute(a.r[0], true)); add(m, g, "glDisableVertexAttribArray", a -> g.attribute(a.r[0], false));
        add(m, g, "glActiveTexture", a -> g.activeTexture(a.r[0])); add(m, g, "glBindTexture", a -> g.bindTexture(a.r[0], a.r[1])); add(m, g, "glTexParameteri", a -> g.parameter(a.r[0], a.r[1], a.r[2]));
        add(m, g, "glTexImage2D", a -> g.image(a.r[0], a.r[1], s(a, 2), a.r[3], s(a, 0), s(a, 3), a.m, s(a, 4))); add(m, g, "glTexSubImage2D", a -> g.part(a.r[0], a.r[2], a.r[3], s(a, 0), s(a, 1), s(a, 2), s(a, 3), a.m, s(a, 4))); add(m, g, "glCompressedTexImage2D", a -> g.compressed(a.r[0], a.r[1], a.r[2], a.r[3], s(a, 0), a.m, s(a, 3)));
        add(m, g, "glBindFramebuffer", a -> g.bindFrame(a.r[1])); add(m, g, "glBindRenderbuffer", a -> g.bindStore(a.r[1])); add(m, g, "glRenderbufferStorage", a -> g.storeSize(a.r[2], a.r[3])); add(m, g, "glFramebufferTexture2D", a -> g.frameTexture(a.r[3])); add(m, g, "glFramebufferRenderbuffer", a -> g.frameStore(a.r[1], a.r[3])); add(m, g, "glCheckFramebufferStatus", a -> a.r[0] = 0x8cd5);
        add(m, g, "glEnable", a -> g.enable(a.r[0], true)); add(m, g, "glDisable", a -> g.enable(a.r[0], false)); add(m, g, "glBlendFunc", a -> g.blend(a.r[0], a.r[1])); add(m, g, "glColorMask", a -> g.mask(a.r[0] != 0, a.r[1] != 0, a.r[2] != 0, a.r[3] != 0)); add(m, g, "glDepthFunc", a -> g.depth(a.r[0])); add(m, g, "glDepthMask", a -> g.depth(a.r[0] != 0)); add(m, g, "glCullFace", a -> g.face(a.r[0]));
        add(m, g, "glViewport", a -> g.viewport(a.r[0], a.r[1], a.r[2], a.r[3])); add(m, g, "glScissor", a -> g.scissor(a.r[0], a.r[1], a.r[2], a.r[3])); add(m, g, "glClearColor", a -> g.clearColor(f(a.r[0]), f(a.r[1]), f(a.r[2]), f(a.r[3]))); add(m, g, "glClearDepthf", a -> g.clearDepth(f(a.r[0]))); add(m, g, "glClear", a -> g.clear(a.r[0]));
        add(m, g, "glDrawElements", a -> g.draw(a.r[0], a.r[1], a.r[3])); add(m, g, "glReadPixels", a -> g.read(a.r[0], a.r[1], a.r[2], a.r[3], a.m, s(a, 2)));
        add(m, g, "glGetIntegerv", a -> { int k = a.r[0], to = a.r[1]; switch (k) { case 0x8894, 0x8895 -> a.w(to, g.bound(k)); case 0x86a2 -> a.w(to, 1); case 0x86a3 -> a.w(to, 0x8d64); default -> a.w(to, 2048); } });
        add(m, g, "glGetString", a -> a.r[0] = lib.get().put(a.r[0] == 0x1f03 ? "GL_OES_compressed_ETC1_RGB8_texture GL_OES_vertex_half_float" : "emulator"));
        for (String n : "glCompileShader glDetachShader glDeleteShader glShaderBinary glFinish glFlush glLineWidth glStencilFunc glStencilMask glStencilOp glClearStencil glValidateProgram glSampleCoverage glGetBooleanv glGetProgramInfoLog glGetShaderInfoLog".split(" ")) add(m, g, n, a -> { });
        add(m, g, "glDrawArrays", a -> g.unknown("glDrawArrays"));
    }
    private static float[] floats(Arm a, int at, int n) { float[] x = new float[n]; for (int i = 0; i < n; i++) x[i] = f(a.w(at + 4 * i)); return x; }
}
