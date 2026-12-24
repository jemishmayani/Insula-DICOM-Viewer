/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Works on the counting step alone (SpineNet.count), without running the network each time.
 *
 *   SpineCount peaks <case base path>...       prints, for each prepared scan, one line with the peaks the network finds
 *                                              and the expert levels ("PEAKS {...}")
 *   SpineCount score <file with such lines>    counts them with the current settings and prints right and wrong names
 *   SpineCount tune <file> <tries> [minutes]   tries random settings and prints the best
 */
public class SpineCount {
    static final class Case { String name; List<SpineNet.Peak> pk = new ArrayList<>(); List<String> gt = new ArrayList<>(); List<double[]> at = new ArrayList<>(); }

    public static void main(String[] a) throws Exception {
        if (a[0].equals("peaks")) {
            for (int i = 1; i < a.length; i++) {
                SpineNet.Grid g = SpinePrep.net(a[i]);
                long t = System.nanoTime();
                List<SpineNet.Peak> pk = SpineNet.peaks(g, SpineNet.run(g));
                JSONObject o = new JSONObject();
                o.put("case", new File(a[i]).getName()); o.put("ms", (System.nanoTime() - t) / 1000000); o.put("grid", g.nx + "x" + g.ny + "x" + g.nz);
                JSONArray l = new JSONArray();
                for (SpineNet.Peak p : pk) {
                    JSONArray e = new JSONArray();
                    for (double c : p.c) e.put(Math.round(c * 10) / 10.0);
                    e.put(Math.round(p.heat * 1000) / 1000.0);
                    StringBuilder sb = new StringBuilder();          // -10 ln(p), 0..92, two digits a level
                    for (double q : p.p) sb.append(String.format("%02d", Math.min(92, Math.round(-10 * Math.log(q + 1e-4)))));
                    e.put(sb.toString());
                    l.put(e);
                }
                o.put("peaks", l);
                JSONObject gt = new JSONObject(new String(Library.readFile(new File(a[i] + "_gt.json")), StandardCharsets.UTF_8));
                o.put("gt", gt.getJSONArray("levels")); o.put("hu", gt.getJSONObject("info").opt("bone_hu"));
                System.out.println("PEAKS " + o);
            }
            System.exit(0);
        }
        List<Case> cs = read(a[1]);
        if (a[0].equals("score")) { for (Case c : cs) show(c); System.out.println(score(cs, true)); return; }
        long t0 = System.nanoTime();
        Random r = new Random(1);
        double[] best = get(); double bs = value(cs);
        System.out.println("start " + bs);
        for (int i = 0; i < Integer.parseInt(a[2]) && System.nanoTime() - t0 < 60e9 * (a.length > 3 ? Double.parseDouble(a[3]) : 5); i++) {
            double[] s = best.clone();
            for (int k = 0; k < s.length; k++) if (r.nextInt(3) == 0) s[k] = Math.max(0.02, s[k] * Math.exp(r.nextGaussian() * 0.25) + (k == 6 ? r.nextGaussian() * 0.4 : 0));
            set(s);
            double v = value(cs);
            if (v > bs) { bs = v; best = s; System.out.println(i + ": " + v + " " + java.util.Arrays.toString(s)); }
        }
        set(best);
        System.out.println(score(cs, true));
    }

    static double[] get() { return new double[]{SpineNet.EVIDENCE, SpineNet.SPREAD, SpineNet.MISSED, SpineNet.ODD13, SpineNet.ODD11, SpineNet.ODD6, SpineNet.HEAT0}; }
    static void set(double[] s) { SpineNet.EVIDENCE = s[0]; SpineNet.SPREAD = s[1]; SpineNet.MISSED = s[2]; SpineNet.ODD13 = s[3]; SpineNet.ODD11 = s[4]; SpineNet.ODD6 = s[5]; SpineNet.HEAT0 = s[6]; }

    static List<Case> read(String f) throws Exception {
        List<Case> l = new ArrayList<>();
        for (String line : new String(Library.readFile(new File(f)), StandardCharsets.UTF_8).split("\n")) {
            int at = line.indexOf("PEAKS {");
            if (at < 0) continue;
            JSONObject o = new JSONObject(line.substring(at + 6));
            Case c = new Case();
            c.name = o.getString("case");
            JSONArray p = o.getJSONArray("peaks");
            for (int i = 0; i < p.length(); i++) {
                JSONArray e = p.getJSONArray(i);
                SpineNet.Peak k = new SpineNet.Peak();
                k.c = new double[]{e.getDouble(0), e.getDouble(1), e.getDouble(2)}; k.heat = e.getDouble(3); k.p = new double[SpineNet.CLASSES];
                for (int q = 0; q < SpineNet.CLASSES; q++) k.p[q] = Math.exp(-Integer.parseInt(e.getString(4).substring(2 * q, 2 * q + 2)) / 10.0);
                c.pk.add(k);
            }
            JSONArray g = o.getJSONArray("gt");
            for (int i = 0; i < g.length(); i++) {
                JSONArray m = g.getJSONObject(i).getJSONArray("c");
                c.gt.add(g.getJSONObject(i).getString("name")); c.at.add(new double[]{m.getDouble(0), m.getDouble(1), m.getDouble(2)});
            }
            l.add(c);
        }
        return l;
    }

    /** For each expert vertebra the chain's vertebra within 20 mm and nearest to it, or null. */
    static SpineNet.Named[] match(Case c, List<SpineNet.Named> ch) {
        SpineNet.Named[] m = new SpineNet.Named[c.gt.size()];
        for (SpineNet.Named v : ch) {
            int b = -1; double bd = 20;
            for (int i = 0; i < m.length; i++) { double d = SpineNet.dist(v.peak.c, c.at.get(i)); if (d < bd) { bd = d; b = i; } }
            if (b >= 0 && (m[b] == null || SpineNet.dist(m[b].peak.c, c.at.get(b)) > bd)) m[b] = v;
        }
        return m;
    }

    static void show(Case c) {
        StringBuilder sb = new StringBuilder();
        SpineNet.Named[] m = match(c, SpineNet.count(c.pk));
        int right = 0;
        for (int i = 0; i < m.length; i++) {
            String n = m[i] == null ? "-" : SpineNet.nameOf(m[i].pos);
            if (n.equals(c.gt.get(i))) right++;
            sb.append(' ').append(c.gt.get(i)).append(n.equals(c.gt.get(i)) ? "" : ">" + n).append(m[i] == null ? "" : String.format("(%.0f)", 100 * m[i].sure));
        }
        System.out.println(c.name + " " + right + "/" + m.length + sb);
    }

    /** What the tuning maximises: right names, with a wrong one costing two, and how honest the certainty is. */
    static double value(List<Case> cs) {
        double n = 0;
        for (Case c : cs) n += c.gt.size();
        return cs.parallelStream().mapToDouble(c -> {
            double v = 0;
            SpineNet.Named[] m = match(c, SpineNet.count(c.pk));
            for (int i = 0; i < m.length; i++) {
                if (m[i] == null) continue;
                boolean ok = SpineNet.nameOf(m[i].pos).equals(c.gt.get(i));
                v += ok ? 1 : -1;
                v += 0.5 * Math.max(-7, Math.log(ok ? m[i].sure + 1e-3 : 1 - m[i].sure + 1e-3));
            }
            return v;
        }).sum() / n;
    }

    static String score(List<Case> cs, boolean table) {
        double[] cut = {0, 0.5, 0.7, 0.8, 0.9, 0.95, 0.98, 0.99, 0.995, 0.999};
        int[] ok = new int[cut.length], no = new int[cut.length]; int n = 0, miss = 0, all = 0;
        for (Case c : cs) {
            SpineNet.Named[] m = match(c, SpineNet.count(c.pk));
            int r = 0;
            for (int i = 0; i < m.length; i++) {
                n++;
                if (m[i] == null) { miss++; continue; }
                boolean y = SpineNet.nameOf(m[i].pos).equals(c.gt.get(i));
                if (y) r++;
                for (int k = 0; k < cut.length; k++) if (m[i].sure >= cut[k]) { if (y) ok[k]++; else no[k]++; }
            }
            if (r == m.length) all++;
        }
        StringBuilder sb = new StringBuilder(cs.size() + " scans, " + n + " vertebrae, " + miss + " not found, " + all + " scans all right\n");
        for (int k = 0; k < cut.length; k++) sb.append(String.format("  sure >= %.3f: %d right, %d wrong (%.1f%% of names right, %.1f%% of vertebrae)%n", cut[k], ok[k], no[k], 100.0 * ok[k] / Math.max(1, ok[k] + no[k]), 100.0 * ok[k] / n));
        return sb.toString();
    }
}
