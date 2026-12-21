// Insula DICOM Viewer
// Copyright (C) 2026 Jemish Mayani
// SPDX-License-Identifier: GPL-3.0-or-later
package com.insula.dicomviewer;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Optional GPU rendering for desktop 3D VRT. The OpenGL renderer (GlDesk) needs Java 22 or newer and a graphics driver
 * with OpenGL 3.3; everything else falls back to the processor renderer (CpuVrt), which gives the same picture.
 *
 * A broken graphics driver can crash the whole Java process rather than throw an error, so before Insula first uses a
 * GPU it starts a separate short-lived process that draws a test volume on it and compares the result with the
 * processor renderer. Only if that succeeds is the GPU used in the app. The result is remembered per app version and
 * Java runtime, so the check runs once.
 */
final class DeskGpu {
    static final String PREF = "vrt_gpu", PROBE = "vrt_gpu_probe";

    interface Renderer {
        String name();
        int[] render(Vol3D v, VrtState s, int w, int h, double step) throws Exception;
        void close();
    }

    private DeskGpu() { }

    static boolean wanted() { return DeskActions.prefs().getBoolean(PREF, true); }

    static String key() { return DeskMain.version() + "|" + System.getProperty("java.home") + "|" + Runtime.version().feature(); }

    /**
     * Written while the graphics card draws 3D and removed when the 3D window closes normally. If it's still there
     * at the next check, Insula ended while the driver was drawing (a driver crash takes the whole app with it), so
     * the GPU is switched off until the user tests it again in Settings.
     */
    static File marker() { return new File(((DeskPlatform) Platform.get()).data, "gpu-in-use"); }

    static void inUse(boolean on) {
        try { if (on) marker().createNewFile(); else marker().delete(); } catch (Exception ignored) { }
    }

    /** The GPU's name if the check passed (running it once if needed), else null. Call off the UI thread. */
    static String check() {
        if (marker().exists() && DeskVrt.openCount() == 0) {
            marker().delete();
            DeskActions.prefs().edit().putString(PROBE, key() + "|fail:Insula closed unexpectedly while the graphics card was drawing 3D, so 3D uses the processor. Turn the GPU on again here to test it once more.").apply();
            return null;
        }
        String cached = DeskActions.prefs().getString(PROBE, "");
        String k = key();
        // a passed check is redone after 30 days: graphics drivers change with system updates
        long when = DeskActions.prefs().getLong(PROBE + "_time", 0);
        if (cached.startsWith(k + "|ok:") && System.currentTimeMillis() - when > 30L * 24 * 3600 * 1000) cached = "";
        if (cached.startsWith(k + "|")) {
            String r = cached.substring(k.length() + 1);
            return r.startsWith("ok:") ? r.substring(3) : null;
        }
        String r = runProbe();
        DeskActions.prefs().edit().putString(PROBE, k + "|" + r).putLong(PROBE + "_time", System.currentTimeMillis()).apply();
        return r.startsWith("ok:") ? r.substring(3) : null;
    }

    /** Why the GPU isn't used, for Settings and the 3D Display panel. */
    static String status() {
        if (Runtime.version().feature() < 22) return "Needs Java 22 or newer; this runtime is Java " + Runtime.version().feature() + ".";
        String cached = DeskActions.prefs().getString(PROBE, "");
        String k = key();
        if (!cached.startsWith(k + "|")) return "Not checked yet: the graphics card is tested the next time 3D opens.";
        String r = cached.substring(k.length() + 1);
        return r.startsWith("ok:") ? "In use: " + r.substring(3) : "Not available: " + r.replaceFirst("^fail:", "");
    }

    static void forget() { DeskActions.prefs().edit().putString(PROBE, "").apply(); }

    /** Creates the renderer on the calling thread, which must make every later call. */
    static Renderer create() throws Throwable {
        Class<?> c = Class.forName("com.insula.dicomviewer.GlDesk");
        return (Renderer) c.getDeclaredConstructor().newInstance();
    }

    static String runProbe() {
        if (Runtime.version().feature() < 22) return "fail:Needs Java 22 or newer.";
        String exe = System.getProperty("os.name", "").toLowerCase().contains("win") ? "java.exe" : "java";
        File jexe = new File(new File(System.getProperty("java.home"), "bin"), exe);
        if (!jexe.isFile()) return "fail:The check program is missing from this Java runtime.";
        List<String> cmd = new ArrayList<>();
        cmd.add(jexe.getPath());
        cmd.add("--enable-native-access=ALL-UNNAMED");
        cmd.add("-Xmx512m");
        cmd.add("-Djava.awt.headless=true");
        cmd.add("-cp");
        cmd.add(System.getProperty("java.class.path"));
        cmd.add(DeskGpu.class.getName());
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
            Process p = pb.start();
            StringBuilder out = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (java.io.InputStream in = p.getInputStream()) { out.append(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)); } catch (Exception ignored) { }
            });
            reader.setDaemon(true);
            reader.start();
            if (!p.waitFor(40, TimeUnit.SECONDS)) { p.destroyForcibly(); return "fail:The graphics driver did not answer in time."; }
            reader.join(2000);
            String last = "";
            for (String line : out.toString().split("\\R")) if (line.startsWith("ok:") || line.startsWith("fail:")) last = line.trim();
            if (p.exitValue() == 0 && last.startsWith("ok:")) return last;
            if (last.startsWith("fail:")) return last;
            return "fail:The graphics driver stopped the test (exit code " + p.exitValue() + ").";
        } catch (Exception e) { return "fail:" + e.getMessage(); }
    }

    /** The check process: draws a small test volume on the GPU and on the processor, and compares them. */
    public static void main(String[] args) {
        Renderer r = null;
        try {
            Platform.set(new DeskPlatform());
            r = create();
            Vol3D v = testVolume();
            VrtState s = new VrtState();
            s.defaults(true, 200);
            s.preset(3, true);
            int w = 96, h = 96;
            int[] gpu = r.render(v, s, w, h, 1.0), cpu = new CpuVrt(v, s).render(w, h, 1.0);
            double diff = meanDiff(gpu, cpu);
            if (diff > 12) { System.out.println("fail:The GPU picture differs from the processor's (" + Math.round(diff) + ")."); System.exit(3); }
            long t0 = System.nanoTime();
            r.render(v, s, 256, 256, 1.0);
            long ms = (System.nanoTime() - t0) / 1_000_000;
            System.out.println("ok:" + r.name().replaceAll("[\\r\\n|]", " ") + (args.length > 0 ? " (" + ms + " ms, difference " + String.format("%.1f", diff) + ")" : ""));
            r.close();
            System.exit(0);
        } catch (Throwable t) {
            Throwable c = t instanceof java.lang.reflect.InvocationTargetException && t.getCause() != null ? t.getCause() : t;
            String m = c instanceof ClassNotFoundException || c instanceof UnsupportedClassVersionError ? "This build has no GPU renderer." : c.getMessage();
            System.out.println("fail:" + (m == null ? c.toString() : m).replaceAll("[\\r\\n|]", " "));
            if (r != null) r.close();
            System.exit(2);
        }
    }

    static double meanDiff(int[] a, int[] b) {
        double s = 0;
        for (int i = 0; i < a.length; i++)
            for (int sh = 0; sh <= 16; sh += 8) s += Math.abs(((a[i] >> sh) & 255) - ((b[i] >> sh) & 255));
        return s / (a.length * 3.0);
    }

    /** A sphere of contrast inside soft tissue next to a bone block. */
    static Vol3D testVolume() {
        int n = 48;
        Vol3D v = new Vol3D(n, n, n, 1, 1, 1, new double[]{-23.5, -23.5, -23.5}, true, 40, 400, -1024, 3071);
        for (int k = 0; k < n; k++) for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) {
            double x = i - 23.5, y = j - 23.5, z = k - 23.5;
            int x0 = v.idx(i, j, k);
            short hu = -1000; byte lab = Seg.BG;
            if (x * x + y * y + z * z < 22 * 22) { hu = 40; lab = Seg.ORGAN; }
            if ((x - 6) * (x - 6) + y * y + z * z < 9 * 9) { hu = 380; lab = Seg.VESSEL; }
            if (x < -6 && x > -16 && Math.abs(y) < 8 && Math.abs(z) < 12) { hu = 900; lab = Seg.BONE; }
            v.hu[x0] = hu; v.labels[x0] = lab;
        }
        return v;
    }
}
