package com.insula.dicomviewer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Splits mixed series into the stacks a reader expects to scroll through: localizer images apart from the real
 * images; one stack per orientation (normals more than 5° apart); per image size; per echo (2 to 8 echoes) and per
 * diffusion b-value (2 to 12 values). Dynamic series (the same positions repeated over time) stay together.
 * Enhanced multi-frame objects are one image each and keep their frames together.
 */
final class Grouping {
    private Grouping() { }

    static final double ANGLE_COS = Math.cos(Math.toRadians(5));

    static List<Library.Series> split(Library.Series se) {
        List<Library.ImageInfo> imgs;
        synchronized (se) { imgs = new ArrayList<>(se.images); }
        List<Library.Series> one = Collections.singletonList(se);
        if (imgs.size() < 2 || se.partOf != null) return one;
        // Orientation clusters (by slice normal).
        List<double[]> normals = new ArrayList<>();
        int[] oc = new int[imgs.size()];
        for (int i = 0; i < imgs.size(); i++) {
            Library.ImageInfo im = imgs.get(i);
            double[] o = im.geo == null || im.geo.length == 0 ? null : im.geo[0].orient;
            if (!im.hasPixels || o == null || o.length < 6 || im.frames > 1) { oc[i] = -1; continue; }
            double[] n = {o[1] * o[5] - o[2] * o[4], o[2] * o[3] - o[0] * o[5], o[0] * o[4] - o[1] * o[3]};
            double l = Math.sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2]);
            if (l < 1e-6) { oc[i] = -1; continue; }
            n[0] /= l; n[1] /= l; n[2] /= l;
            int found = -1;
            for (int k = 0; k < normals.size(); k++) {
                double[] m = normals.get(k);
                if (Math.abs(m[0] * n[0] + m[1] * n[1] + m[2] * n[2]) >= ANGLE_COS) { found = k; break; }
            }
            if (found < 0) { normals.add(n); found = normals.size() - 1; }
            oc[i] = found;
        }
        java.util.Set<Integer> echoes = new java.util.TreeSet<>();
        java.util.Set<Long> bvals = new java.util.TreeSet<>();
        for (Library.ImageInfo im : imgs) { if (im.echo > 0) echoes.add(im.echo); if (im.bValue >= 0) bvals.add(Math.round(im.bValue)); }
        boolean byEcho = echoes.size() >= 2 && echoes.size() <= 8 && repeatsPositions(imgs);
        boolean byB = bvals.size() >= 2 && bvals.size() <= 12 && repeatsPositions(imgs);
        // Group images by key, in a stable order.
        Map<String, List<Library.ImageInfo>> groups = new LinkedHashMap<>();
        Map<String, String> names = new LinkedHashMap<>();
        for (int i = 0; i < imgs.size(); i++) {
            Library.ImageInfo im = imgs.get(i);
            boolean loc = im.imageType.contains("LOCALIZER") || im.imageType.contains("SCOUT");
            StringBuilder key = new StringBuilder(), name = new StringBuilder();
            if (loc) { key.append("loc"); name.append("Localizer"); }
            else {
                if (oc[i] >= 0 && normals.size() > 1) { key.append('o').append(planeKey(normals.get(oc[i]))); name.append(planeName(normals.get(oc[i]))); }
                if (byEcho && im.echo > 0) { key.append("e").append(im.echo); sep(name).append("Echo ").append(im.echo); }
                if (byB && im.bValue >= 0) { key.append("b").append(Math.round(im.bValue)); sep(name).append("b=").append(Math.round(im.bValue)); }
            }
            key.append('s').append(im.rows).append('x').append(im.cols);
            String k = key.toString();
            List<Library.ImageInfo> g = groups.get(k);
            if (g == null) { g = new ArrayList<>(); groups.put(k, g); names.put(k, name.toString()); }
            g.add(im);
        }
        if (groups.size() < 2) return one;
        // Sizes only matter if they're the sole difference within a name: label them.
        Map<String, Integer> nameCount = new LinkedHashMap<>();
        for (String n : names.values()) nameCount.put(n, nameCount.containsKey(n) ? nameCount.get(n) + 1 : 1);
        List<String> keys = new ArrayList<>(groups.keySet());
        // Localizers last, then by size of the stack (largest first), then by key for stability.
        final Map<String, List<Library.ImageInfo>> fg = groups;
        Collections.sort(keys, new Comparator<String>() {
            public int compare(String a, String b) {
                boolean la = a.startsWith("loc"), lb = b.startsWith("loc");
                if (la != lb) return la ? 1 : -1;
                int c = Integer.compare(fg.get(b).size(), fg.get(a).size());
                return c != 0 ? c : a.compareTo(b);
            }
        });
        List<Library.Series> out = new ArrayList<>();
        Map<String, Integer> used = new LinkedHashMap<>();
        for (String k : keys) {
            List<Library.ImageInfo> g = groups.get(k);
            String n = names.get(k);
            Library.ImageInfo f = g.get(0);
            if (n.isEmpty()) n = f.cols + "×" + f.rows;
            else if (nameCount.get(n) > 1 && sizesDiffer(groups, names, n)) n = n + ", " + f.cols + "×" + f.rows;
            int dup = used.containsKey(n) ? used.get(n) + 1 : 1;
            used.put(n, dup);
            if (dup > 1) n += " (" + dup + ")";
            out.add(new Library.Series(se, se.uid + "#" + k, n, g));
        }
        return out;
    }

    static boolean sizesDiffer(Map<String, List<Library.ImageInfo>> groups, Map<String, String> names, String n) {
        String size = null;
        for (Map.Entry<String, String> e : names.entrySet()) {
            if (!e.getValue().equals(n)) continue;
            Library.ImageInfo f = groups.get(e.getKey()).get(0);
            String sz = f.cols + "x" + f.rows;
            if (size == null) size = sz; else if (!size.equals(sz)) return true;
        }
        return false;
    }

    static StringBuilder sep(StringBuilder b) { if (b.length() > 0) b.append(", "); return b; }

    /** True when several images share a position (echoes or b-values interleaved at the same slice). */
    static boolean repeatsPositions(List<Library.ImageInfo> imgs) {
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Library.ImageInfo im : imgs) {
            double[] p = im.geo == null || im.geo.length == 0 ? null : im.geo[0].pos;
            if (p == null) continue;
            String k = Math.round(p[0] * 10) + "," + Math.round(p[1] * 10) + "," + Math.round(p[2] * 10);
            if (!seen.add(k)) return true;
        }
        return false;
    }

    static String planeKey(double[] n) {
        // Sign-free, rounded to 0.1 so the key is stable for a cluster.
        int s = (n[0] + n[1] + n[2]) < 0 ? -1 : 1;
        return String.format(Locale.ROOT, "%.1f,%.1f,%.1f", n[0] * s, n[1] * s, n[2] * s).replace("-0.0", "0.0");
    }

    static String planeName(double[] n) {
        double ax = Math.abs(n[0]), ay = Math.abs(n[1]), az = Math.abs(n[2]);
        String p = az >= ax && az >= ay ? "Axial" : ay >= ax ? "Coronal" : "Sagittal";
        double m = Math.min(1, Math.max(az, Math.max(ax, ay)));
        long tilt = Math.round(Math.toDegrees(Math.acos(m)));
        return tilt < 2 ? p : p + " tilted " + tilt + "°";
    }
}
