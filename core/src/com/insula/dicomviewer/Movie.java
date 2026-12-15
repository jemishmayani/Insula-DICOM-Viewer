/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;

/**
 * 3D videos. Keyframes are camera positions (orientation, zoom, pan); the video moves smoothly between them
 * (orientation by spherical interpolation, the rest linearly, with ease-in and ease-out), or turns once around the
 * patient when there's only one. Frames are written as an MJPEG AVI, which plays in Windows Media Player, VLC,
 * QuickTime-compatible players, and PowerPoint.
 */
public final class Movie {
    private Movie() { }

    /** One camera position. */
    public static final class Key {
        final double[] q = new double[4];   // orientation quaternion
        double zoom, panX, panY;
        Key(VrtState.Camera c) { toQuat(c.R, q); zoom = c.zoom; panX = c.panX; panY = c.panY; }
    }

    public static Key key(VrtState.Camera c) { return new Key(c); }

    /** Number of frames for keys (seconds per move between keys, or for the whole turn with one key). */
    public static int frames(int keys, double secondsPerMove, int fps) { return Math.max(2, (int) Math.round((keys <= 1 ? 1 : keys - 1) * secondsPerMove * fps) + 1); }

    /** Sets cam to frame f of n. */
    public static void at(List<Key> keys, int f, int n, VrtState.Camera cam) {
        if (keys.isEmpty()) return;
        if (keys.size() == 1) {
            Key k = keys.get(0);
            fromQuat(k.q, cam.R);
            cam.zoom = k.zoom; cam.panX = k.panX; cam.panY = k.panY;
            cam.spin(2 * Math.PI * f / (double) n);   // a full turn, without repeating the first frame at the end
            return;
        }
        double t = f / (double) Math.max(1, n - 1) * (keys.size() - 1);
        int a = Math.min(keys.size() - 2, (int) Math.floor(t));
        double u = t - a;
        u = u * u * (3 - 2 * u);   // ease in and out
        Key k0 = keys.get(a), k1 = keys.get(a + 1);
        double[] q = slerp(k0.q, k1.q, u);
        fromQuat(q, cam.R);
        cam.zoom = k0.zoom + (k1.zoom - k0.zoom) * u;
        cam.panX = k0.panX + (k1.panX - k0.panX) * u;
        cam.panY = k0.panY + (k1.panY - k0.panY) * u;
    }

    static double[] slerp(double[] a, double[] b, double t) {
        double d = a[0] * b[0] + a[1] * b[1] + a[2] * b[2] + a[3] * b[3];
        double[] bb = b.clone();
        if (d < 0) { d = -d; for (int i = 0; i < 4; i++) bb[i] = -bb[i]; }
        double[] out = new double[4];
        if (d > 0.9995) { for (int i = 0; i < 4; i++) out[i] = a[i] + (bb[i] - a[i]) * t; }
        else {
            double th = Math.acos(d), s = Math.sin(th), wa = Math.sin((1 - t) * th) / s, wb = Math.sin(t * th) / s;
            for (int i = 0; i < 4; i++) out[i] = a[i] * wa + bb[i] * wb;
        }
        double l = Math.sqrt(out[0] * out[0] + out[1] * out[1] + out[2] * out[2] + out[3] * out[3]);
        for (int i = 0; i < 4; i++) out[i] /= l;
        return out;
    }

    /** Rotation matrix (rows: right, up, back) to quaternion {w, x, y, z}. */
    static void toQuat(double[] m, double[] q) {
        double tr = m[0] + m[4] + m[8];
        if (tr > 0) { double s = Math.sqrt(tr + 1) * 2; q[0] = 0.25 * s; q[1] = (m[7] - m[5]) / s; q[2] = (m[2] - m[6]) / s; q[3] = (m[3] - m[1]) / s; }
        else if (m[0] > m[4] && m[0] > m[8]) { double s = Math.sqrt(1 + m[0] - m[4] - m[8]) * 2; q[0] = (m[7] - m[5]) / s; q[1] = 0.25 * s; q[2] = (m[1] + m[3]) / s; q[3] = (m[2] + m[6]) / s; }
        else if (m[4] > m[8]) { double s = Math.sqrt(1 + m[4] - m[0] - m[8]) * 2; q[0] = (m[2] - m[6]) / s; q[1] = (m[1] + m[3]) / s; q[2] = 0.25 * s; q[3] = (m[5] + m[7]) / s; }
        else { double s = Math.sqrt(1 + m[8] - m[0] - m[4]) * 2; q[0] = (m[3] - m[1]) / s; q[1] = (m[2] + m[6]) / s; q[2] = (m[5] + m[7]) / s; q[3] = 0.25 * s; }
    }

    static void fromQuat(double[] q, double[] m) {
        double w = q[0], x = q[1], y = q[2], z = q[3];
        m[0] = 1 - 2 * (y * y + z * z); m[1] = 2 * (x * y - z * w); m[2] = 2 * (x * z + y * w);
        m[3] = 2 * (x * y + z * w); m[4] = 1 - 2 * (x * x + z * z); m[5] = 2 * (y * z - x * w);
        m[6] = 2 * (x * z - y * w); m[7] = 2 * (y * z + x * w); m[8] = 1 - 2 * (x * x + y * y);
    }

    // ---------------- MJPEG AVI ----------------
    /** Writes JPEG frames into an AVI file; call add() per frame and close() at the end. */
    public static final class Avi implements java.io.Closeable {
        final RandomAccessFile f;
        final int w, h, fps;
        final List<long[]> index = new ArrayList<>();   // {offset in movi, size}
        long moviStart, riffSizePos, moviSizePos, framesPos, framesPos2;
        int count;

        public Avi(File out, int w, int h, int fps) throws IOException {
            this.w = w; this.h = h; this.fps = fps;
            out.delete();
            f = new RandomAccessFile(out, "rw");
            str("RIFF"); riffSizePos = f.getFilePointer(); i32(0); str("AVI ");
            str("LIST"); long hdrl = f.getFilePointer(); i32(0); str("hdrl");
            str("avih"); i32(56);
            i32(1000000 / fps); i32(0); i32(0); i32(0x10);   // us per frame, max bytes/s, padding, AVIF_HASINDEX
            framesPos = f.getFilePointer(); i32(0); i32(0); i32(1); i32(0); i32(w); i32(h); i32(0); i32(0); i32(0); i32(0);
            str("LIST"); long strl = f.getFilePointer(); i32(0); str("strl");
            str("strh"); i32(56); str("vids"); str("MJPG"); i32(0); i32(0); i32(0); i32(1); i32(fps); i32(0);
            framesPos2 = f.getFilePointer(); i32(0); i32(0); i32(-1); i32(0); i16(0); i16(0); i16(w); i16(h);
            str("strf"); i32(40); i32(40); i32(w); i32(h); i16(1); i16(24); str("MJPG"); i32(w * h * 3); i32(0); i32(0); i32(0); i32(0);
            patch(strl, f.getFilePointer() - strl - 4);
            patch(hdrl, f.getFilePointer() - hdrl - 4);
            str("LIST"); moviSizePos = f.getFilePointer(); i32(0); str("movi");
            moviStart = f.getFilePointer() - 4;
        }

        public void add(byte[] jpeg) throws IOException {
            long off = f.getFilePointer() - moviStart;
            str("00dc"); i32(jpeg.length); f.write(jpeg);
            if (jpeg.length % 2 == 1) f.write(0);
            index.add(new long[]{off, jpeg.length});
            count++;
        }

        public void close() throws IOException {
            patch(moviSizePos, f.getFilePointer() - moviSizePos - 4);
            str("idx1"); i32(index.size() * 16);
            for (long[] e : index) { str("00dc"); i32(0x10); i32((int) e[0]); i32((int) e[1]); }
            patch(riffSizePos, f.getFilePointer() - 8);
            patch(framesPos, count);
            patch(framesPos2, count);
            f.close();
        }

        void str(String s) throws IOException { f.write(s.getBytes("US-ASCII")); }
        void i32(int v) throws IOException { f.write(v & 255); f.write((v >>> 8) & 255); f.write((v >>> 16) & 255); f.write((v >>> 24) & 255); }
        void i16(int v) throws IOException { f.write(v & 255); f.write((v >>> 8) & 255); }
        void patch(long pos, long v) throws IOException { long cur = f.getFilePointer(); f.seek(pos); i32((int) v); f.seek(cur); }
    }
}
