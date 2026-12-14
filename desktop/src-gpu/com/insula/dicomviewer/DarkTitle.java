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

/**
 * Windows 10 (20H1) and 11: asks the window manager for a dark title bar (DWMWA_USE_IMMERSIVE_DARK_MODE), so windows
 * don't have a white strip above Insula's dark interface. Java 22+ (foreign-function interface); loaded by reflection.
 */
final class DarkTitle {
    static MethodHandle findWindow, setAttr;
    static Arena arena;

    private DarkTitle() { }

    static synchronized void init() throws Throwable {
        if (setAttr != null) return;
        arena = Arena.ofShared();
        Linker l = Linker.nativeLinker();
        SymbolLookup user = SymbolLookup.libraryLookup("user32", arena), dwm = SymbolLookup.libraryLookup("dwmapi", arena);
        findWindow = l.downcallHandle(user.find("FindWindowW").orElseThrow(), FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        setAttr = l.downcallHandle(dwm.find("DwmSetWindowAttribute").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
    }

    /** Finds the native window by a temporary unique title and switches its title bar to dark. Call on the UI thread. */
    public static void apply(java.awt.Window w) {
        try {
            init();
            String title = w instanceof java.awt.Frame ? ((java.awt.Frame) w).getTitle() : w instanceof java.awt.Dialog ? ((java.awt.Dialog) w).getTitle() : null;
            if (title == null) return;
            String tmp = "insula-" + System.nanoTime();
            setTitle(w, tmp);
            try (Arena a = Arena.ofConfined()) {
                MemorySegment name = a.allocate(2L * (tmp.length() + 1));
                for (int i = 0; i < tmp.length(); i++) name.setAtIndex(ValueLayout.JAVA_CHAR, i, tmp.charAt(i));
                MemorySegment hwnd = (MemorySegment) findWindow.invokeExact(MemorySegment.NULL, name);
                if (hwnd.address() != 0) {
                    MemorySegment on = a.allocate(4);
                    on.set(ValueLayout.JAVA_INT, 0, 1);
                    int r = (int) setAttr.invokeExact(hwnd, 20, on, 4);           // DWMWA_USE_IMMERSIVE_DARK_MODE
                    if (r != 0) { int r2 = (int) setAttr.invokeExact(hwnd, 19, on, 4); }   // older Windows 10 builds
                    MemorySegment col = a.allocate(4);
                    col.set(ValueLayout.JAVA_INT, 0, 0x002A2828);                  // caption colour (0x00BBGGRR), Windows 11
                    int r3 = (int) setAttr.invokeExact(hwnd, 35, col, 4);
                }
            } finally { setTitle(w, title); }
        } catch (Throwable ignored) { }
    }

    static void setTitle(java.awt.Window w, String t) {
        if (w instanceof java.awt.Frame) ((java.awt.Frame) w).setTitle(t);
        else if (w instanceof java.awt.Dialog) ((java.awt.Dialog) w).setTitle(t);
    }
}
