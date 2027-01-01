package emu.gles;

/** A pair of shaders, translated to Java by Glsl. */
public interface Shader {
    /** @param u all uniforms  @param a attributes, 4 numbers each  @param o gets gl_Position and behind it the varyings */
    void vertex(float[] u, float[] a, float[] o);
    /** @param v varyings  @param c gets the color  @param f room for a color that was read from a texture
     *  @return false if nothing is to be drawn here */
    boolean fragment(float[] u, Texture[] t, float[] v, float x, float y, float[] c, float[] f);
}
