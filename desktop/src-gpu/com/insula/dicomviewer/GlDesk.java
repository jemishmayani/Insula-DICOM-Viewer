// Insula DICOM Viewer
// Copyright (C) 2026 Jemish Mayani
// SPDX-License-Identifier: GPL-3.0-or-later
package com.insula.dicomviewer;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * GPU ray casting on the desktop: the same shader as Android (res/raw/vrt_frag.glsl), run through the system's OpenGL
 * driver with Java's built-in foreign-function interface, so no third-party library is needed. It renders into an
 * offscreen framebuffer and reads the pixels back for Swing to draw.
 *
 * Contexts: EGL on Linux, WGL with a hidden window on Windows, CGL on macOS. Every call must come from the one thread
 * that created the renderer. Needs Java 22 or newer; this class is compiled separately and loaded by reflection
 * (DeskGpu), so older Java runtimes simply keep the processor renderer.
 */
final class GlDesk implements DeskGpu.Renderer {
    static final ValueLayout.OfInt I = ValueLayout.JAVA_INT;
    static final ValueLayout.OfFloat F = ValueLayout.JAVA_FLOAT;
    static final java.lang.foreign.AddressLayout A = ValueLayout.ADDRESS;

    // OpenGL constants
    static final int TEXTURE_3D = 0x806F, TEXTURE_2D = 0x0DE1, R16F = 0x822D, RED = 0x1903, HALF_FLOAT = 0x140B, R8 = 0x8229,
            UNSIGNED_BYTE = 0x1401, RGBA = 0x1908, RGBA8 = 0x8058, LINEAR = 0x2601, NEAREST = 0x2600, MIN_FILTER = 0x2801,
            MAG_FILTER = 0x2800, WRAP_S = 0x2802, WRAP_T = 0x2803, WRAP_R = 0x8072, CLAMP = 0x812F, UNPACK_ALIGNMENT = 0x0CF5,
            PACK_ALIGNMENT = 0x0D05, FRAMEBUFFER = 0x8D40, COLOR0 = 0x8CE0, FB_COMPLETE = 0x8CD5, TEXTURE0 = 0x84C0,
            ARRAY_BUFFER = 0x8892, STATIC_DRAW = 0x88E4, FLOAT = 0x1406, TRIANGLE_STRIP = 5, VERTEX_SHADER = 0x8B31,
            FRAGMENT_SHADER = 0x8B30, COMPILE_STATUS = 0x8B81, LINK_STATUS = 0x8B82, RENDERER = 0x1F01, VENDOR = 0x1F00,
            VERSION = 0x1F02, OUT_OF_MEMORY = 0x0505, MAX_3D = 0x8073;

    final Arena arena = Arena.ofShared();
    final Linker linker = Linker.nativeLinker();
    final String os = System.getProperty("os.name", "").toLowerCase();
    SymbolLookup glLib;
    MethodHandle getProc;                                   // eglGetProcAddress / wglGetProcAddress, or null
    final Map<String, MethodHandle> fns = new HashMap<>();
    String name = "GPU";

    // platform handles
    MemorySegment eglDpy, eglCtx, eglSurf, hwnd, hdc, hglrc, cglCtx;
    MethodHandle eglTerminate, eglDestroyContext, wglDeleteContext, wglMakeCurrent, destroyWindow, releaseDc, cglDestroy, cglSetCurrent;

    MemorySegment mat;
    int prog, vao, vbo, texVol, texLab, texTf, fbo, fboTex, fboW, fboH;
    Vol3D lastVol;
    int lastEdits = -1;
    byte[] lastTable;

    GlDesk() throws Throwable {
        try {
            if (os.contains("win")) initWgl();
            else if (os.contains("mac")) initCgl();
            else initEgl();
            setup();
        } catch (Throwable t) { close(); throw t; }
    }

    // ---------------- contexts ----------------
    MethodHandle fn(SymbolLookup lib, String n, FunctionDescriptor fd) {
        Optional<MemorySegment> a = lib.find(n);
        if (a.isEmpty()) throw new IllegalStateException("Missing " + n);
        return linker.downcallHandle(a.get(), fd);
    }

    MemorySegment ints(int... v) {
        MemorySegment m = arena.allocate(4L * v.length);
        for (int i = 0; i < v.length; i++) m.setAtIndex(I, i, v[i]);
        return m;
    }

    void initEgl() throws Throwable {
        SymbolLookup egl = SymbolLookup.libraryLookup("libEGL.so.1", arena);
        MethodHandle getDisplay = fn(egl, "eglGetDisplay", FunctionDescriptor.of(A, A));
        MethodHandle init = fn(egl, "eglInitialize", FunctionDescriptor.of(I, A, A, A));
        MethodHandle bind = fn(egl, "eglBindAPI", FunctionDescriptor.of(I, I));
        MethodHandle choose = fn(egl, "eglChooseConfig", FunctionDescriptor.of(I, A, A, A, I, A));
        MethodHandle create = fn(egl, "eglCreateContext", FunctionDescriptor.of(A, A, A, A, A));
        MethodHandle pbuf = fn(egl, "eglCreatePbufferSurface", FunctionDescriptor.of(A, A, A, A));
        MethodHandle current = fn(egl, "eglMakeCurrent", FunctionDescriptor.of(I, A, A, A, A));
        eglTerminate = fn(egl, "eglTerminate", FunctionDescriptor.of(I, A));
        eglDestroyContext = fn(egl, "eglDestroyContext", FunctionDescriptor.of(I, A, A));
        getProc = fn(egl, "eglGetProcAddress", FunctionDescriptor.of(A, A));
        MemorySegment major = arena.allocate(4), minor = arena.allocate(4);
        eglDpy = (MemorySegment) getDisplay.invokeExact(MemorySegment.NULL);
        int ok = eglDpy.address() == 0 ? 0 : (int) init.invokeExact(eglDpy, major, minor);
        if (ok == 0) {
            // No display server: try Mesa's surfaceless platform.
            Optional<MemorySegment> gp = egl.find("eglGetPlatformDisplay");
            if (gp.isEmpty()) throw new IllegalStateException("EGL has no display");
            MethodHandle getPlat = linker.downcallHandle(gp.get(), FunctionDescriptor.of(A, I, A, A));
            eglDpy = (MemorySegment) getPlat.invokeExact(0x31DD, MemorySegment.NULL, MemorySegment.NULL);
            if (eglDpy.address() == 0 || (int) init.invokeExact(eglDpy, major, minor) == 0) throw new IllegalStateException("EGL could not start");
        }
        if ((int) bind.invokeExact(0x30A2) == 0) throw new IllegalStateException("EGL has no desktop OpenGL");
        MemorySegment cfg = arena.allocate(A), num = arena.allocate(4);
        MemorySegment attrs = ints(0x3033, 0x1, 0x3040, 0x8, 0x3038);   // pbuffer surface, OpenGL renderable
        if ((int) choose.invokeExact(eglDpy, attrs, cfg, 1, num) == 0 || num.get(I, 0) < 1) throw new IllegalStateException("No EGL configuration");
        MemorySegment config = cfg.get(A, 0);
        eglCtx = (MemorySegment) create.invokeExact(eglDpy, config, MemorySegment.NULL, ints(0x3098, 3, 0x30FB, 3, 0x30FD, 1, 0x3038));
        if (eglCtx.address() == 0) throw new IllegalStateException("No OpenGL 3.3 context");
        eglSurf = (MemorySegment) pbuf.invokeExact(eglDpy, config, ints(0x3057, 16, 0x3056, 16, 0x3038));
        if ((int) current.invokeExact(eglDpy, eglSurf, eglSurf, eglCtx) == 0) throw new IllegalStateException("EGL could not make the context current");
        glLib = SymbolLookup.libraryLookup(libGl(), arena);
    }

    static String libGl() {
        for (String p : new String[]{"libOpenGL.so.0", "libGL.so.1"}) {
            try (Arena a = Arena.ofConfined()) { SymbolLookup.libraryLookup(p, a); return p; } catch (Throwable ignored) { }
        }
        return "libGL.so.1";
    }

    void initWgl() throws Throwable {
        SymbolLookup user = SymbolLookup.libraryLookup("user32", arena), gdi = SymbolLookup.libraryLookup("gdi32", arena);
        glLib = SymbolLookup.libraryLookup("opengl32", arena);
        MethodHandle createWindow = fn(user, "CreateWindowExW", FunctionDescriptor.of(A, I, A, A, I, I, I, I, I, A, A, A, A));
        MethodHandle getDc = fn(user, "GetDC", FunctionDescriptor.of(A, A));
        releaseDc = fn(user, "ReleaseDC", FunctionDescriptor.of(I, A, A));
        destroyWindow = fn(user, "DestroyWindow", FunctionDescriptor.of(I, A));
        MethodHandle choosePf = fn(gdi, "ChoosePixelFormat", FunctionDescriptor.of(I, A, A));
        MethodHandle setPf = fn(gdi, "SetPixelFormat", FunctionDescriptor.of(I, A, I, A));
        MethodHandle createCtx = fn(glLib, "wglCreateContext", FunctionDescriptor.of(A, A));
        wglMakeCurrent = fn(glLib, "wglMakeCurrent", FunctionDescriptor.of(I, A, A));
        wglDeleteContext = fn(glLib, "wglDeleteContext", FunctionDescriptor.of(I, A));
        getProc = fn(glLib, "wglGetProcAddress", FunctionDescriptor.of(A, A));
        MemorySegment cls = wide("STATIC"), title = wide("Insula GPU");
        hwnd = (MemorySegment) createWindow.invokeExact(0, cls, title, 0x80000000 /* WS_POPUP */, 0, 0, 16, 16,
                MemorySegment.NULL, MemorySegment.NULL, MemorySegment.NULL, MemorySegment.NULL);
        if (hwnd.address() == 0) throw new IllegalStateException("No window for OpenGL");
        hdc = (MemorySegment) getDc.invokeExact(hwnd);
        MemorySegment pfd = arena.allocate(40);
        pfd.set(ValueLayout.JAVA_SHORT, 0, (short) 40);
        pfd.set(ValueLayout.JAVA_SHORT, 2, (short) 1);
        pfd.set(I, 4, 0x4 | 0x20 | 0x1);          // draw to window, support OpenGL, double buffer
        pfd.set(ValueLayout.JAVA_BYTE, 8, (byte) 0);  // RGBA
        pfd.set(ValueLayout.JAVA_BYTE, 9, (byte) 32);
        pfd.set(ValueLayout.JAVA_BYTE, 23, (byte) 24);
        pfd.set(ValueLayout.JAVA_BYTE, 24, (byte) 8);
        int pf = (int) choosePf.invokeExact(hdc, pfd);
        if (pf == 0 || (int) setPf.invokeExact(hdc, pf, pfd) == 0) throw new IllegalStateException("No OpenGL pixel format");
        hglrc = (MemorySegment) createCtx.invokeExact(hdc);
        if (hglrc.address() == 0 || (int) wglMakeCurrent.invokeExact(hdc, hglrc) == 0) throw new IllegalStateException("No OpenGL context");
    }

    MemorySegment wide(String s) {
        MemorySegment m = arena.allocate(2L * (s.length() + 1));
        for (int i = 0; i < s.length(); i++) m.setAtIndex(ValueLayout.JAVA_CHAR, i, s.charAt(i));
        m.setAtIndex(ValueLayout.JAVA_CHAR, s.length(), (char) 0);
        return m;
    }

    void initCgl() throws Throwable {
        glLib = SymbolLookup.libraryLookup("/System/Library/Frameworks/OpenGL.framework/OpenGL", arena);
        MethodHandle choose = fn(glLib, "CGLChoosePixelFormat", FunctionDescriptor.of(I, A, A, A));
        MethodHandle create = fn(glLib, "CGLCreateContext", FunctionDescriptor.of(I, A, A, A));
        MethodHandle destroyPf = fn(glLib, "CGLDestroyPixelFormat", FunctionDescriptor.of(I, A));
        cglSetCurrent = fn(glLib, "CGLSetCurrentContext", FunctionDescriptor.of(I, A));
        cglDestroy = fn(glLib, "CGLDestroyContext", FunctionDescriptor.of(I, A));
        MemorySegment pix = arena.allocate(A), npix = arena.allocate(4);
        // OpenGL 3.2+ core (macOS gives 4.1), hardware accelerated, allowing the integrated GPU on dual-GPU Macs.
        int err = (int) choose.invokeExact(ints(99, 0x3200, 73, 96, 0), pix, npix);
        if (err != 0 || pix.get(A, 0).address() == 0) err = (int) choose.invokeExact(ints(99, 0x3200, 0), pix, npix);
        if (err != 0 || pix.get(A, 0).address() == 0) throw new IllegalStateException("No OpenGL pixel format (" + err + ")");
        MemorySegment ctx = arena.allocate(A);
        err = (int) create.invokeExact(pix.get(A, 0), MemorySegment.NULL, ctx);
        int ignored = (int) destroyPf.invokeExact(pix.get(A, 0));
        if (err != 0) throw new IllegalStateException("No OpenGL context (" + err + ")");
        cglCtx = ctx.get(A, 0);
        if ((int) cglSetCurrent.invokeExact(cglCtx) != 0) throw new IllegalStateException("OpenGL context not current");
    }

    // ---------------- OpenGL calls ----------------
    MethodHandle gl(String n, FunctionDescriptor fd) throws Throwable {
        MethodHandle h = fns.get(n);
        if (h != null) return h;
        MemorySegment addr = MemorySegment.NULL;
        if (getProc != null) {
            MemorySegment p = (MemorySegment) getProc.invokeExact(arena.allocateFrom(n));
            long v = p.address();
            if (v != 0 && v != 1 && v != 2 && v != 3 && v != -1) addr = p;   // wglGetProcAddress returns small values on failure
        }
        if (addr.address() == 0) {
            Optional<MemorySegment> o = glLib.find(n);
            if (o.isEmpty()) throw new IllegalStateException("The OpenGL driver has no " + n);
            addr = o.get();
        }
        h = linker.downcallHandle(addr, fd);
        fns.put(n, h);
        return h;
    }

    static final FunctionDescriptor V_I = FunctionDescriptor.ofVoid(I), V_II = FunctionDescriptor.ofVoid(I, I),
            V_III = FunctionDescriptor.ofVoid(I, I, I), V_IA = FunctionDescriptor.ofVoid(I, A), I_I = FunctionDescriptor.of(I, I),
            I_V = FunctionDescriptor.of(I);

    void call1(String n, int a) throws Throwable { gl(n, V_I).invokeExact(a); }
    void call2(String n, int a, int b) throws Throwable { gl(n, V_II).invokeExact(a, b); }
    void call3(String n, int a, int b, int c) throws Throwable { gl(n, V_III).invokeExact(a, b, c); }
    int gen(String n) throws Throwable { MemorySegment m = arena.allocate(4); gl(n, V_IA).invokeExact(1, m); return m.get(I, 0); }
    int error() throws Throwable { return (int) gl("glGetError", I_V).invokeExact(); }

    String str(int what) throws Throwable {
        MemorySegment p = (MemorySegment) gl("glGetString", FunctionDescriptor.of(A, I)).invokeExact(what);
        return p.address() == 0 ? "" : p.reinterpret(4096).getString(0);
    }

    final Map<String, Integer> locs = new HashMap<>();

    /** Uniform locations, looked up once (each lookup allocates native memory that lives until close). */
    int loc(String n) throws Throwable {
        Integer l = locs.get(n);
        if (l != null) return l;
        int v = (int) gl("glGetUniformLocation", FunctionDescriptor.of(I, I, A)).invokeExact(prog, arena.allocateFrom(n));
        locs.put(n, v);
        return v;
    }
    void u1i(String n, int v) throws Throwable { gl("glUniform1i", V_II).invokeExact(loc(n), v); }
    void u1f(String n, float v) throws Throwable { gl("glUniform1f", FunctionDescriptor.ofVoid(I, F)).invokeExact(loc(n), v); }
    void u2f(String n, float a, float b) throws Throwable { gl("glUniform2f", FunctionDescriptor.ofVoid(I, F, F)).invokeExact(loc(n), a, b); }
    void u3f(String n, float a, float b, float c) throws Throwable { gl("glUniform3f", FunctionDescriptor.ofVoid(I, F, F, F)).invokeExact(loc(n), a, b, c); }

    void texParam(int target, int p, int v) throws Throwable { call3("glTexParameteri", target, p, v); }

    void tex3d(int internal, int nx, int ny, int nz, int format, int type, MemorySegment data) throws Throwable {
        gl("glTexImage3D", FunctionDescriptor.ofVoid(I, I, I, I, I, I, I, I, I, A)).invokeExact(TEXTURE_3D, 0, internal, nx, ny, nz, 0, format, type, data);
    }

    void tex2d(int internal, int w, int h, int format, int type, MemorySegment data) throws Throwable {
        gl("glTexImage2D", FunctionDescriptor.ofVoid(I, I, I, I, I, I, I, I, A)).invokeExact(TEXTURE_2D, 0, internal, w, h, 0, format, type, data);
    }

    // ---------------- setup ----------------
    void setup() throws Throwable {
        String version = str(VERSION);
        name = str(RENDERER).trim();
        if (name.isEmpty()) throw new IllegalStateException("The OpenGL driver did not start");
        int major = 0, minor = 0;
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)\\.(\\d+)").matcher(version);
            if (m.find()) { major = Integer.parseInt(m.group(1)); minor = Integer.parseInt(m.group(2)); }
        } catch (Exception ignored) { }
        if (major < 3 || (major == 3 && minor < 3)) throw new IllegalStateException("OpenGL 3.3 is needed; this driver has " + version);
        MemorySegment m = arena.allocate(4);
        gl("glGetIntegerv", V_IA).invokeExact(MAX_3D, m);
        if (m.get(I, 0) < 256) throw new IllegalStateException("3D textures are too small on this GPU");
        prog = program(shader("vrt_vert.glsl"), shader("vrt_frag.glsl"));
        vao = gen("glGenVertexArrays");
        call1("glBindVertexArray", vao);
        vbo = gen("glGenBuffers");
        call2("glBindBuffer", ARRAY_BUFFER, vbo);
        MemorySegment quad = arena.allocate(32);
        float[] q = {-1, -1, 1, -1, -1, 1, 1, 1};
        for (int i = 0; i < 8; i++) quad.setAtIndex(F, i, q[i]);
        gl("glBufferData", FunctionDescriptor.ofVoid(I, ValueLayout.JAVA_LONG, A, I)).invokeExact(ARRAY_BUFFER, 32L, quad, STATIC_DRAW);
        call1("glEnableVertexAttribArray", 0);
        gl("glVertexAttribPointer", FunctionDescriptor.ofVoid(I, I, I, ValueLayout.JAVA_BYTE, I, ValueLayout.JAVA_LONG)).invokeExact(0, 2, FLOAT, (byte) 0, 0, 0L);
        texVol = gen("glGenTextures"); texLab = gen("glGenTextures"); texTf = gen("glGenTextures");
        if (error() != 0) throw new IllegalStateException("OpenGL setup failed");
    }

    /** Desktop GLSL 3.30 from the OpenGL ES 3.00 shader shared with Android. */
    static String shader(String file) throws Exception {
        java.io.InputStream in = GlDesk.class.getResourceAsStream("/shaders/" + file);
        if (in == null) throw new IllegalStateException("Missing shader " + file);
        String s;
        try (in) { s = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8); }
        s = s.replace("#version 300 es", "#version 330 core").replaceAll("(?m)^precision .*$", "");
        return s.replace("in vec2 aPos;", "layout(location = 0) in vec2 aPos;");
    }

    int program(String vs, String fs) throws Throwable {
        int v = compile(VERTEX_SHADER, vs), f = compile(FRAGMENT_SHADER, fs);
        int p = (int) gl("glCreateProgram", I_V).invokeExact();
        call2("glAttachShader", p, v);
        call2("glAttachShader", p, f);
        gl("glBindAttribLocation", FunctionDescriptor.ofVoid(I, I, A)).invokeExact(p, 0, arena.allocateFrom("aPos"));
        call1("glLinkProgram", p);
        MemorySegment ok = arena.allocate(4);
        gl("glGetProgramiv", FunctionDescriptor.ofVoid(I, I, A)).invokeExact(p, LINK_STATUS, ok);
        if (ok.get(I, 0) == 0) throw new IllegalStateException("Shader link failed: " + log("glGetProgramInfoLog", p));
        return p;
    }

    int compile(int type, String src) throws Throwable {
        int s = (int) gl("glCreateShader", I_I).invokeExact(type);
        MemorySegment strs = arena.allocate(A);
        strs.set(A, 0, arena.allocateFrom(src));
        gl("glShaderSource", FunctionDescriptor.ofVoid(I, I, A, A)).invokeExact(s, 1, strs, MemorySegment.NULL);
        call1("glCompileShader", s);
        MemorySegment ok = arena.allocate(4);
        gl("glGetShaderiv", FunctionDescriptor.ofVoid(I, I, A)).invokeExact(s, COMPILE_STATUS, ok);
        if (ok.get(I, 0) == 0) throw new IllegalStateException("Shader compile failed: " + log("glGetShaderInfoLog", s));
        return s;
    }

    String log(String fn, int obj) throws Throwable {
        MemorySegment buf = arena.allocate(4096), len = arena.allocate(4);
        gl(fn, FunctionDescriptor.ofVoid(I, I, A, A)).invokeExact(obj, 4096, len, buf);
        return buf.getString(0);
    }

    // ---------------- rendering ----------------
    @Override public String name() { return name; }

    void upload(Vol3D v, VrtState s) throws Throwable {
        boolean newVol = v != lastVol;
        if (newVol) {
            try (Arena a = Arena.ofConfined()) {
                MemorySegment m = a.allocate(2L * v.n(), 2);
                short[] hu = v.hu;
                for (int x = 0, n = v.n(); x < n; x++) m.setAtIndex(ValueLayout.JAVA_SHORT, x, Vol3D.toHalf(hu[x]));
                call1("glActiveTexture", TEXTURE0);
                call2("glBindTexture", TEXTURE_3D, texVol);
                call2("glPixelStorei", UNPACK_ALIGNMENT, 2);
                tex3d(R16F, v.nx, v.ny, v.nz, RED, HALF_FLOAT, m);
                params3d(LINEAR);
            }
            checkMemory("volume");
        }
        if (newVol || v.edits != lastEdits) {
            int edits = v.edits;
            try (Arena a = Arena.ofConfined()) {
                MemorySegment m = a.allocate(v.n());
                MemorySegment.copy(v.labels, 0, m, ValueLayout.JAVA_BYTE, 0, v.n());
                call1("glActiveTexture", TEXTURE0);
                call2("glBindTexture", TEXTURE_3D, texLab);
                call2("glPixelStorei", UNPACK_ALIGNMENT, 1);
                tex3d(R8, v.nx, v.ny, v.nz, RED, UNSIGNED_BYTE, m);
                params3d(NEAREST);
            }
            checkMemory("tissue map");
            lastEdits = edits;
        }
        lastVol = v;
        byte[] t = s.table(v.huMin, v.huMax);
        if (lastTable == null || !java.util.Arrays.equals(t, lastTable)) {
            lastTable = t;
            try (Arena a = Arena.ofConfined()) {
                MemorySegment m = a.allocate(t.length);
                MemorySegment.copy(t, 0, m, ValueLayout.JAVA_BYTE, 0, t.length);
                call1("glActiveTexture", TEXTURE0);
                call2("glBindTexture", TEXTURE_2D, texTf);
                call2("glPixelStorei", UNPACK_ALIGNMENT, 1);
                tex2d(RGBA8, 256, 8, RGBA, UNSIGNED_BYTE, m);
                texParam(TEXTURE_2D, MIN_FILTER, LINEAR); texParam(TEXTURE_2D, MAG_FILTER, LINEAR);
                texParam(TEXTURE_2D, WRAP_S, CLAMP); texParam(TEXTURE_2D, WRAP_T, CLAMP);
            }
        }
    }

    void params3d(int filter) throws Throwable {
        texParam(TEXTURE_3D, MIN_FILTER, filter); texParam(TEXTURE_3D, MAG_FILTER, filter);
        texParam(TEXTURE_3D, WRAP_S, CLAMP); texParam(TEXTURE_3D, WRAP_T, CLAMP); texParam(TEXTURE_3D, WRAP_R, CLAMP);
    }

    void checkMemory(String what) throws Throwable {
        int e = error();
        if (e == OUT_OF_MEMORY) { lastVol = null; throw new IllegalStateException("The GPU ran out of memory for the " + what + "."); }
        if (e != 0) { lastVol = null; throw new IllegalStateException("The GPU couldn't load the " + what + " (error " + e + ")."); }
    }

    void ensureFbo(int w, int h) throws Throwable {
        if (fbo != 0 && fboW == w && fboH == h) return;
        if (fbo != 0) {
            MemorySegment t = ints(fbo);
            gl("glDeleteFramebuffers", V_IA).invokeExact(1, t);
            t.set(I, 0, fboTex);
            gl("glDeleteTextures", V_IA).invokeExact(1, t);
        }
        fboTex = gen("glGenTextures");
        call1("glActiveTexture", TEXTURE0);
        call2("glBindTexture", TEXTURE_2D, fboTex);
        tex2d(RGBA8, w, h, RGBA, UNSIGNED_BYTE, MemorySegment.NULL);
        texParam(TEXTURE_2D, MIN_FILTER, NEAREST); texParam(TEXTURE_2D, MAG_FILTER, NEAREST);
        fbo = gen("glGenFramebuffers");
        call2("glBindFramebuffer", FRAMEBUFFER, fbo);
        gl("glFramebufferTexture2D", FunctionDescriptor.ofVoid(I, I, I, I, I)).invokeExact(FRAMEBUFFER, COLOR0, TEXTURE_2D, fboTex, 0);
        int st = (int) gl("glCheckFramebufferStatus", I_I).invokeExact(FRAMEBUFFER);
        if (st != FB_COMPLETE) { fbo = 0; throw new IllegalStateException("The GPU can't draw offscreen (" + Integer.toHexString(st) + ")"); }
        fboW = w; fboH = h;
    }

    @Override public synchronized int[] render(Vol3D v, VrtState s, int w, int h, double step) throws Exception {
        try {
            upload(v, s);
            ensureFbo(w, h);
            call2("glBindFramebuffer", FRAMEBUFFER, fbo);
            gl("glViewport", FunctionDescriptor.ofVoid(I, I, I, I)).invokeExact(0, 0, w, h);
            call1("glUseProgram", prog);
            call1("glActiveTexture", TEXTURE0);
            call2("glBindTexture", TEXTURE_3D, texVol);
            call1("glActiveTexture", TEXTURE0 + 1);
            call2("glBindTexture", TEXTURE_3D, texLab);
            call1("glActiveTexture", TEXTURE0 + 2);
            call2("glBindTexture", TEXTURE_2D, texTf);
            u1i("uVol", 0); u1i("uLab", 1); u1i("uTf", 2);
            float[] r = s.cam.toModel();
            if (mat == null) mat = arena.allocate(36);
            for (int i = 0; i < 9; i++) mat.setAtIndex(F, i, r[i]);
            gl("glUniformMatrix3fv", FunctionDescriptor.ofVoid(I, I, ValueLayout.JAVA_BYTE, A)).invokeExact(loc("uToModel"), 1, (byte) 0, mat);
            double[] hf = v.half();
            u3f("uHalf", (float) hf[0], (float) hf[1], (float) hf[2]);
            u3f("uN", v.nx, v.ny, v.nz);
            u3f("uClipLo", s.clipLo[0], s.clipLo[1], s.clipLo[2]);
            u3f("uClipHi", s.clipHi[0], s.clipHi[1], s.clipHi[2]);
            gl("glUniform4f", FunctionDescriptor.ofVoid(I, F, F, F, F)).invokeExact(loc("uPlane"), s.plane[0], s.plane[1], s.plane[2], s.plane[3]);
            u2f("uPan", (float) s.cam.panX, (float) s.cam.panY);
            u1f("uZoom", (float) s.cam.zoom); u1f("uAspect", w / (float) h); u1f("uStepScale", (float) step);
            u1f("uHuMin", v.huMin); u1f("uHuMax", v.huMax);
            u1f("uKa", s.ka); u1f("uKd", s.kd); u1f("uKs", s.ks); u1f("uShin", s.shin); u1f("uSurface", s.surface);
            u2f("uWin", (float) s.winC, (float) s.winW);
            u3f("uBg", ((s.bg >> 16) & 255) / 255f, ((s.bg >> 8) & 255) / 255f, (s.bg & 255) / 255f);
            u1i("uMode", s.mode); u1i("uVis", s.visMask());
            call1("glBindVertexArray", vao);
            call3("glDrawArrays", TRIANGLE_STRIP, 0, 4);
            int[] out = new int[w * h];
            try (Arena a = Arena.ofConfined()) {
                MemorySegment px = a.allocate(4L * w * h);
                call2("glPixelStorei", PACK_ALIGNMENT, 1);
                gl("glReadPixels", FunctionDescriptor.ofVoid(I, I, I, I, I, I, A)).invokeExact(0, 0, w, h, RGBA, UNSIGNED_BYTE, px);
                int e = error();
                if (e != 0) throw new IllegalStateException("The GPU reported error " + e + " while drawing.");
                byte[] b = px.toArray(ValueLayout.JAVA_BYTE);
                for (int y = 0; y < h; y++) {
                    int src = (h - 1 - y) * w * 4, dst = y * w;           // OpenGL rows start at the bottom
                    for (int x = 0; x < w; x++, src += 4) out[dst + x] = 0xFF000000 | ((b[src] & 255) << 16) | ((b[src + 1] & 255) << 8) | (b[src + 2] & 255);
                }
            }
            return out;
        } catch (Exception e) { throw e; } catch (Throwable t) { throw new Exception(t.getMessage() == null ? t.toString() : t.getMessage(), t); }
    }

    @Override public synchronized void close() {
        try {
            if (cglCtx != null) { int a = (int) cglSetCurrent.invokeExact(MemorySegment.NULL); int b = (int) cglDestroy.invokeExact(cglCtx); cglCtx = null; }
            if (hglrc != null && hglrc.address() != 0) { int a = (int) wglMakeCurrent.invokeExact(MemorySegment.NULL, MemorySegment.NULL); int b = (int) wglDeleteContext.invokeExact(hglrc); hglrc = null; }
            if (hdc != null && hwnd != null && hdc.address() != 0) { int a = (int) releaseDc.invokeExact(hwnd, hdc); hdc = null; }
            if (hwnd != null && hwnd.address() != 0) { int a = (int) destroyWindow.invokeExact(hwnd); hwnd = null; }
            if (eglDpy != null && eglDpy.address() != 0) {
                if (eglCtx != null && eglCtx.address() != 0) { int a = (int) eglDestroyContext.invokeExact(eglDpy, eglCtx); }
                int b = (int) eglTerminate.invokeExact(eglDpy);
                eglDpy = null;
            }
        } catch (Throwable ignored) { }
        // the native memory and the GL libraries this window loaded go with it (they leaked with every 3D window)
        try { arena.close(); } catch (Throwable ignored) { }
    }
}
