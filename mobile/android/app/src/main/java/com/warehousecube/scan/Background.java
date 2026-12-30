package com.warehousecube.scan;

import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import com.google.ar.core.Coordinates2d;
import com.google.ar.core.Frame;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/** Draws the camera image of the AR session behind everything: one textured rectangle over the whole view. */
final class Background {
    private static final String VERTEX = "attribute vec4 a_Position; attribute vec2 a_TexCoord; varying vec2 v_TexCoord;"
            + "void main() { gl_Position = a_Position; v_TexCoord = a_TexCoord; }";
    private static final String FRAGMENT = "#extension GL_OES_EGL_image_external : require\n"
            + "precision mediump float; varying vec2 v_TexCoord; uniform samplerExternalOES sTexture;"
            + "void main() { gl_FragColor = texture2D(sTexture, v_TexCoord); }";
    private static final float[] QUAD = {-1, -1, 1, -1, -1, 1, 1, 1};

    private final FloatBuffer quad = buffer(8);
    private final FloatBuffer tex = buffer(8);
    private int texture = -1, program, position, texCoord, sampler;
    /** What went wrong when the drawing was set up; empty when nothing did. */
    private final StringBuilder problem = new StringBuilder();
    private int drawn, lastError;

    private static FloatBuffer buffer(int floats) {
        return ByteBuffer.allocateDirect(floats * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    }

    int texture() {
        return texture;
    }

    /** On the GL thread, once the surface exists. */
    void create() {
        int[] names = new int[1];
        GLES20.glGenTextures(1, names, 0);
        texture = names[0];
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        int vs = shader(GLES20.GL_VERTEX_SHADER, VERTEX), fs = shader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT);
        program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, vs);
        GLES20.glAttachShader(program, fs);
        GLES20.glLinkProgram(program);
        int[] linked = new int[1];
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0);
        if (linked[0] == 0) {
            problem.append("link: ").append(GLES20.glGetProgramInfoLog(program)).append(" ");
        }
        sampler = GLES20.glGetUniformLocation(program, "sTexture");
        drawn = 0;
        position = GLES20.glGetAttribLocation(program, "a_Position");
        texCoord = GLES20.glGetAttribLocation(program, "a_TexCoord");
        quad.put(QUAD).position(0);
    }

    private int shader(int type, String code) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, code);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) {
            problem.append(type == GLES20.GL_VERTEX_SHADER ? "vertex: " : "fragment: ").append(GLES20.glGetShaderInfoLog(s)).append(" ");
        }
        return s;
    }

    /** The state of the drawing in a line, for finding a fault on a phone that cannot be looked into. */
    String report() {
        return "GL " + (problem.length() == 0 ? "ok" : problem.toString().trim()) + " · tex " + texture + " prog " + program + " at " + position + "/" + texCoord
                + "/" + sampler + " · err " + Integer.toHexString(lastError) + " · uv " + String.format(java.util.Locale.US, "%.2f,%.2f %.2f,%.2f %.2f,%.2f %.2f,%.2f",
                tex.get(0), tex.get(1), tex.get(2), tex.get(3), tex.get(4), tex.get(5), tex.get(6), tex.get(7)) + " · frames " + drawn + " · no image " + noImage + " · px " + pixels;
    }

    void draw(Frame frame) {
        if (frame.hasDisplayGeometryChanged() || tex.get(7) == 0 && tex.get(6) == 0 && tex.get(0) == 0 && tex.get(1) == 0 && tex.get(2) == 0) {
            quad.position(0);
            tex.position(0);
            frame.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, quad, Coordinates2d.TEXTURE_NORMALIZED, tex);
        }
        if (frame.getTimestamp() == 0) {
            noImage++;
            return;                                    // the camera has given no image yet
        }
        quad.position(0);
        tex.position(0);
        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glDisable(GLES20.GL_CULL_FACE);
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST);
        GLES20.glDepthMask(false);
        GLES20.glColorMask(true, true, true, true);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);     // the pointers below are to memory, not into a buffer the session left bound
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture);
        GLES20.glUseProgram(program);
        GLES20.glUniform1i(sampler, 0);
        GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 0, quad);
        GLES20.glVertexAttribPointer(texCoord, 2, GLES20.GL_FLOAT, false, 0, tex);
        GLES20.glEnableVertexAttribArray(position);
        GLES20.glEnableVertexAttribArray(texCoord);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisableVertexAttribArray(position);
        GLES20.glDisableVertexAttribArray(texCoord);
        GLES20.glDepthMask(true);
        int error = GLES20.glGetError();
        if (error != GLES20.GL_NO_ERROR) {
            lastError = error;
        }
        drawn++;
        if (probe && drawn % 30 == 1) {
            // the colour of five places of what was just drawn: is the camera image in the picture at all
            int[] view = new int[4];
            GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, view, 0);
            java.nio.ByteBuffer px = java.nio.ByteBuffer.allocateDirect(4);
            StringBuilder out = new StringBuilder();
            float[][] at = {{0.5f, 0.5f}, {0.25f, 0.25f}, {0.75f, 0.25f}, {0.25f, 0.75f}, {0.75f, 0.75f}};
            for (float[] p : at) {
                px.position(0);
                GLES20.glReadPixels((int) (view[2] * p[0]), (int) (view[3] * p[1]), 1, 1, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, px);
                out.append(String.format("%02x%02x%02x%02x ", px.get(0), px.get(1), px.get(2), px.get(3)));
            }
            pixels = out.toString().trim() + " view " + view[2] + "x" + view[3];
        }
    }

    boolean probe;
    private int noImage;
    private String pixels = "";
}
