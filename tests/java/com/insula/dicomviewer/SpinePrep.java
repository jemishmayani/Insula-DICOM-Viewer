/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Turns a raw CT (see SpineEval) into the two small volumes the spine labels work on, made exactly as the app makes
 * them, so that a test run can keep hundreds of scans: base.vol.gz (the 3D volume of quality tier 2) and base.net.gz
 * (the 3 mm grid of the vertebra network), described by base.prep.json.
 *
 * Usage: SpinePrep <case base path>...
 */
public class SpinePrep {
    public static void main(String[] a) throws Exception {
        for (String base : a) {
            Vol3D v = SpineEval.load(base, 2);
            write(base + ".vol.gz", v.hu);
            SpineNet.Grid g = SpineNet.grid(volume(base));
            write(base + ".net.gz", g.hu);
            JSONObject o = new JSONObject();
            o.put("vol", head(v.nx, v.ny, v.nz, v.sx, v.origin));
            o.put("net", head(g.nx, g.ny, g.nz, g.s, g.origin));
            java.nio.file.Files.write(new File(base + ".prep.json").toPath(), o.toString().getBytes(StandardCharsets.UTF_8));
        }
        System.exit(0);
    }

    static JSONObject head(int nx, int ny, int nz, double s, double[] org) throws Exception {
        JSONObject h = new JSONObject();
        h.put("nx", nx); h.put("ny", ny); h.put("nz", nz); h.put("s", s); h.put("origin", new JSONArray(org));
        return h;
    }

    /** The raw scan as the app's own volume of a series. */
    static Volume volume(String base) throws Exception {
        JSONObject j = new JSONObject(new String(Library.readFile(new File(base + ".json")), StandardCharsets.UTF_8));
        int nx = j.getInt("nx"), ny = j.getInt("ny"), nz = j.getInt("nz");
        JSONArray sp = j.getJSONArray("sp"), or = j.getJSONArray("origin");
        short[] src = new short[nx * ny * nz];
        try (RandomAccessFile r = new RandomAccessFile(base + ".raw", "r")) {
            byte[] d = new byte[(int) r.length()];
            r.readFully(d);
            ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(src);
        }
        return new Volume(src, nx, ny, nz, new double[]{or.getDouble(0), or.getDouble(1), or.getDouble(2)},
                new double[]{sp.getDouble(0), 0, 0}, new double[]{0, sp.getDouble(1), 0}, new double[]{0, 0, sp.getDouble(2)});
    }

    static void write(String f, short[] d) throws Exception {
        ByteBuffer b = ByteBuffer.allocate(d.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        b.asShortBuffer().put(d);
        try (OutputStream o = new GZIPOutputStream(new FileOutputStream(f), 1 << 16)) { o.write(b.array()); }
    }

    static short[] read(String f, int n) throws Exception {
        byte[] b = new byte[n * 2];
        try (InputStream in = new GZIPInputStream(new FileInputStream(f), 1 << 16)) {
            int at = 0, r;
            while (at < b.length && (r = in.read(b, at, b.length - at)) > 0) at += r;
            if (at < b.length) throw new Exception("short file " + f);
        }
        short[] d = new short[n];
        ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(d);
        return d;
    }

    static Vol3D vol(String base) throws Exception {
        JSONObject h = new JSONObject(new String(Library.readFile(new File(base + ".prep.json")), StandardCharsets.UTF_8)).getJSONObject("vol");
        int nx = h.getInt("nx"), ny = h.getInt("ny"), nz = h.getInt("nz");
        double s = h.getDouble("s");
        Vol3D v = new Vol3D(nx, ny, nz, s, s, s, org(h), true, 300, 800, -1024, 3071);
        System.arraycopy(read(base + ".vol.gz", nx * ny * nz), 0, v.hu, 0, nx * ny * nz);
        return v;
    }

    static SpineNet.Grid net(String base) throws Exception {
        JSONObject h = new JSONObject(new String(Library.readFile(new File(base + ".prep.json")), StandardCharsets.UTF_8)).getJSONObject("net");
        int nx = h.getInt("nx"), ny = h.getInt("ny"), nz = h.getInt("nz");
        return new SpineNet.Grid(nx, ny, nz, h.getDouble("s"), org(h), read(base + ".net.gz", nx * ny * nz));
    }

    static double[] org(JSONObject h) throws Exception { JSONArray a = h.getJSONArray("origin"); return new double[]{a.getDouble(0), a.getDouble(1), a.getDouble(2)}; }
}
