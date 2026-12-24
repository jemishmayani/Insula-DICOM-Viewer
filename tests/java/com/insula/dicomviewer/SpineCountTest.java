/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

/**
 * The counting step of the spine labels (SpineNet.count, Spine.name) on made-up spines of known anatomy: what the
 * network would report is written down directly, with neighbouring levels hard to tell apart.
 */
public class SpineCountTest {
    static int fails;

    static void check(String what, boolean ok, String detail) { System.out.println((ok ? "PASS " : "FAIL ") + what + "  " + detail); if (!ok) fails++; }

    /** A spine from the head down with the usual spacing times size; blur: how many levels the looks are off by, typically. */
    static List<SpineNet.Peak> spine(int[] pos, double size, double blur, long seed) {
        Random r = new Random(seed);
        List<SpineNet.Peak> l = new ArrayList<>();
        double z = 0;
        for (int i = 0; i < pos.length; i++) {
            if (i > 0) {
                int p = pos[i - 1], q = pos[i];
                if (q == SpineNet.T13 || p == SpineNet.T13) z -= SpineNet.GAP[SpineNet.T12] * size;
                else if (p == SpineNet.T12 - 1 && q == SpineNet.L1) z -= SpineNet.GAP[SpineNet.T12] * size;      // eleven ribs
                else for (int a = p > SpineNet.T13 ? p - 1 : p; a < (q > SpineNet.T13 ? q - 1 : q); a++) z -= SpineNet.GAP[a] * size;
            }
            l.add(peak(new double[]{r.nextGaussian() * 2, 20 * Math.sin(z / 150), z + r.nextGaussian() * 1.5}, 0.8, pos[i], blur, r));
        }
        return l;
    }

    static SpineNet.Peak peak(double[] c, double heat, int pos, double blur, Random r) {
        SpineNet.Peak k = new SpineNet.Peak();
        k.c = c; k.heat = heat; k.p = new double[SpineNet.CLASSES];
        double sum = 0, off = r.nextGaussian() * 0.4 * blur;
        for (int q = 0; q < SpineNet.NPOS; q++) sum += k.p[SpineNet.classOf(q)] = Math.exp(-Math.pow((q - pos - off) / blur, 2) / 2) + 1e-4;
        for (int q = 0; q < SpineNet.CLASSES; q++) k.p[q] /= sum;
        return k;
    }

    static int[] range(int a, int b, int... leaveOut) {
        List<Integer> l = new ArrayList<>();
        for (int i = a; i <= b; i++) { boolean out = false; for (int x : leaveOut) out |= x == i; if (!out) l.add(i); }
        int[] r = new int[l.size()];
        for (int i = 0; i < r.length; i++) r[i] = l.get(i);
        return r;
    }

    static String names(List<SpineNet.Named> l) { StringBuilder s = new StringBuilder(); for (SpineNet.Named v : l) s.append(SpineNet.nameOf(v.pos)).append(' '); return s.toString().trim(); }
    static String names(int[] p) { StringBuilder s = new StringBuilder(); for (int v : p) s.append(SpineNet.nameOf(v)).append(' '); return s.toString().trim(); }

    static void right(String what, int[] pos, double size, double blur) {
        int ok = 0, n = 30; String last = "";
        for (int i = 0; i < n; i++) { String g = names(SpineNet.count(spine(pos, size, blur, i))); if (g.equals(names(pos))) ok++; else last = g; }
        check(what, ok >= n - 1, ok + " of " + n + " counted right" + (last.isEmpty() ? "" : ", once as " + last));
    }

    public static void main(String[] a) throws Exception {
        final int T13 = SpineNet.T13, L1 = SpineNet.L1;
        right("whole spine", range(0, 24, T13), 1, 1.2);
        right("small person", range(0, 24, T13), 0.82, 1.2);
        right("large person", range(7, 24, T13), 1.2, 1.2);
        right("neck", range(0, 9), 1, 0.8);
        right("lumbar", range(17, 24, T13), 1, 0.8);
        right("one vertebra not seen", range(3, 24, T13, 12), 1, 1);
        right("thirteen thoracic", range(10, 24), 1, 0.35);
        right("eleven thoracic", range(10, 24, T13, SpineNet.T12), 1, 0.35);
        right("six lumbar", range(14, 25, T13), 1, 0.6);

        // a false peak beside the spine and one between two vertebrae
        List<SpineNet.Peak> l = spine(range(7, 24, T13), 1, 1, 5);
        Random r = new Random(9);
        l.add(peak(new double[]{70, 30, -150}, 0.4, 12, 1, r));
        l.add(peak(new double[]{2, 0, (l.get(5).c[2] + l.get(6).c[2]) / 2}, 0.3, 12, 1, r));
        Collections.sort(l, new Comparator<SpineNet.Peak>() { public int compare(SpineNet.Peak x, SpineNet.Peak y) { return Double.compare(y.c[2], x.c[2]); } });
        String got = names(SpineNet.count(l));
        check("false peaks are left out", got.equals(names(range(7, 24, T13))), got);

        // looks that tell nothing: whatever the count, it must not claim to be sure
        l = spine(range(10, 15), 1, 1000, 3);
        double sure = 0;
        for (SpineNet.Named v : SpineNet.count(l)) sure = Math.max(sure, v.sure);
        check("no name without evidence", sure < Spine.ASK, "surest " + Math.round(100 * sure) + "%");
        check("empty scan", SpineNet.count(new ArrayList<SpineNet.Peak>()).isEmpty(), "");

        // names, question marks and moving the labels
        Spine.Result s = new Spine.Result();
        int[] pos = {17, 18, 20, 21, 22}; double[] su = {0.999, 0.999, 0.999, 0.9, 0.3};
        for (int i = 0; i < pos.length; i++) { Spine.Level v = new Spine.Level(); v.c = new double[3]; v.pos = pos[i]; v.sure = su[i]; s.levels.add(v); }
        Spine.name(s);
        check("names", line(s).equals("T11 T12 L1 L2? V5"), line(s));
        Spine.shift(s, 1);
        check("moved up one", line(s).equals("T12 L1 L2 L3? V5"), line(s));
        Spine.shift(s, -2);
        check("moved down one", line(s).equals("T10 T11 T12 L1? V5"), line(s));
        s.shift = 0; s.levels.get(2).pos = T13; s.levels.get(3).pos = L1; s.levels.get(4).pos = L1 + 1;
        Spine.name(s);
        check("with T13", line(s).equals("T11 T12 T13 L1? V5"), line(s));
        if (fails > 0) { System.out.println(fails + " failed"); System.exit(1); }
    }

    static String line(Spine.Result s) { StringBuilder b = new StringBuilder(); for (Spine.Level l : s.levels) b.append(l.name).append(' '); return b.toString().trim(); }
}
