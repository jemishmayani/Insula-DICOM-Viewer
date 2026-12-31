/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;


import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public final class Library {

    public static final class Geo {
        public double[] pos, orient;
        public double rowSp, colSp, thick, slope = 1, intercept = 0, wc = Double.NaN, ww = Double.NaN, sliceLoc = Double.NaN;
        /** Where the pixel size came from when not Pixel Spacing: "ultrasound region", or null. */
        public String calib;
        /** Multiplier from stored PET values (Bq/ml) to SUV (body weight), or 0. */
        public double suv;
        /** What the values are ("HU", "Bq/ml", "mg/ml" …), "" when the file doesn't say. */
        public String units = "";
        /** Height ÷ width of a pixel, for images with no pixel size. */
        public double pixelAspect = 1;
        /** Patient Orientation: the way rows and columns run, for images without Image Orientation (Patient); or null. */
        public String[] patientOrient;
        /** Ultrasound regions with their own scale (see RawImage.regions), or null. */
        public double[][] regions;
    }

    public static final class ImageInfo {
        public File file;
        public String sopUid, sopClass, studyUid, seriesUid, frameOfRef, patientName, patientId, birthDate, sex, age,
                studyDate, studyTime, studyDesc, accession, seriesDesc, modality, bodyPart, institution, ts;
        public int seriesNumber, instanceNumber, frames, rows, cols;
        /** Image Type (0008,0008), Echo Number (0018,0086), and diffusion b-value (0018,9087; -1 when absent), for splitting mixed series. */
        public String imageType = "";
        public int echo;
        public double bValue = -1;
        /** Acquisition (or content) time of day in seconds, NaN when absent; for time–intensity curves of dynamic stacks. */
        public double acqTime = Double.NaN;
        public boolean burnedIn, hasPixels;
        public double frameTime;
        /** Frame Time Vector (0018,1065): ms from the previous frame to each frame (entry 0 is 0), or null. */
        public double[] frameTimes;
        /** Angiography (DSA) hints from the file: mask frames (0-based), operation, shift, pixel meaning, viewing mode. */
        public int[] maskFrames;
        public String maskOp = "", pixelRelation = "", viewMode = "";
        public int tidOffset;
        public double[] maskShift;
        public Geo[] geo;

        public Geo geo(int f) { return geo[Math.min(f, geo.length - 1)]; }

        static ImageInfo from(File f, Dicom.DataSet ds) {
            ImageInfo i = new ImageInfo();
            i.file = f;
            i.sopUid = ds.str(0x00080018);
            i.sopClass = ds.str(0x00080016);
            i.studyUid = ds.str(0x0020000D);
            // Files without a Study or Series UID (some screen captures and scans) are grouped by patient, date and
            // series number: one shared "unknown" study would put two patients' files under the first one's name.
            if (i.studyUid.isEmpty()) i.studyUid = "unknown-study." + Integer.toHexString((ds.str(0x00100020) + "|" + ds.str(0x00100010) + "|" + ds.str(0x00080020)).hashCode());
            i.seriesUid = ds.str(0x0020000E);
            if (i.seriesUid.isEmpty()) i.seriesUid = i.studyUid + ".unknown-series." + ds.str(0x00200011) + "." + ds.str(0x00080060);
            i.frameOfRef = ds.getString(0x00200052);
            i.patientName = pn(ds.str(0x00100010));
            i.patientId = ds.str(0x00100020);
            i.birthDate = ds.str(0x00100030);
            i.sex = ds.str(0x00100040);
            i.age = ds.str(0x00101010);
            i.studyDate = ds.str(0x00080020);
            i.studyTime = ds.str(0x00080030);
            i.studyDesc = ds.str(0x00081030);
            i.accession = ds.str(0x00080050);
            i.seriesDesc = ds.str(0x0008103E);
            i.modality = ds.str(0x00080060);
            i.bodyPart = ds.str(0x00180015);
            i.institution = ds.str(0x00080080);
            i.ts = ds.transferSyntax;
            i.seriesNumber = ds.getInt(0x00200011, 0);
            i.instanceNumber = ds.getInt(0x00200013, 0);
            i.frames = Math.max(1, ds.getInt(0x00280008, 1));
            i.rows = ds.getInt(0x00280010, 0);
            i.imageType = ds.str(0x00080008).toUpperCase(java.util.Locale.ROOT);
            i.echo = ds.getInt(0x00180086, 0);
            i.bValue = ds.getDouble(0x00189087, -1);
            i.cols = ds.getInt(0x00280011, 0);
            i.burnedIn = "YES".equalsIgnoreCase(ds.getString(0x00280301));
            i.frameTime = ds.getDouble(0x00181063, 0);
            String at = ds.str(0x00080032).trim();
            if (at.isEmpty()) at = ds.str(0x00080033).trim();
            if (at.length() >= 4) i.acqTime = Pet.tod(at);
            double[] ftv = ds.getDoubles(0x00181065);
            if (ftv != null && ftv.length > 1) i.frameTimes = ftv;
            i.pixelRelation = ds.str(0x00281040).trim().toUpperCase(java.util.Locale.ROOT);
            i.viewMode = ds.str(0x00281090).trim().toUpperCase(java.util.Locale.ROOT);
            for (int k = 0; ; k++) {   // Mask Subtraction Sequence: the first usable item wins
                Dicom.DataSet m = ds.item(0x00286100, k);
                if (m == null) break;
                String op = m.str(0x00286101).trim().toUpperCase(java.util.Locale.ROOT);
                int[] mf = m.getIntArray(0x00286110);
                if (op.equals("AVG_SUB") && mf != null && mf.length > 0) {
                    int n = 0;
                    for (int v : mf) if (v >= 1 && v <= i.frames) n++;
                    if (n == 0) continue;
                    i.maskFrames = new int[n];
                    n = 0;
                    for (int v : mf) if (v >= 1 && v <= i.frames) i.maskFrames[n++] = v - 1;
                    java.util.Arrays.sort(i.maskFrames);
                } else if (op.equals("TID") || op.equals("REV_TID")) {
                    i.tidOffset = m.getInt(0x00286120, 0);
                    if (i.tidOffset == 0) continue;
                } else continue;
                i.maskOp = op;
                double[] sh = m.getDoubles(0x00286114);
                if (sh != null && sh.length >= 2 && (sh[0] != 0 || sh[1] != 0)) i.maskShift = new double[]{sh[0], sh[1]};
                break;
            }
            i.hasPixels = ds.has(Dicom.PIXEL_DATA) && i.rows > 0 && i.cols > 0;
            boolean enh = ds.has(0x52009230) || ds.has(0x52009229);
            if (enh && i.frames > 1) {
                i.geo = new Geo[i.frames];
                for (int k = 0; k < i.frames; k++) i.geo[k] = geoFrom(ds, k, true);
            } else i.geo = new Geo[]{geoFrom(ds, 0, enh)};
            return i;
        }
    }

    static String pn(String s) {
        int eq = s.indexOf('=');
        if (eq >= 0) s = s.substring(0, eq);
        String[] p = s.split("\\^");
        StringBuilder sb = new StringBuilder();
        // Family^Given^Middle^Prefix^Suffix -> "Family, Given Middle"
        if (p.length > 0) sb.append(p[0].trim());
        if (p.length > 1 && !p[1].trim().isEmpty()) { sb.append(", ").append(p[1].trim()); if (p.length > 2 && !p[2].trim().isEmpty()) sb.append(' ').append(p[2].trim()); }
        return sb.toString().trim();
    }

    static Dicom.DataSet fg(Dicom.DataSet ds, int frame, int seqTag) {
        Dicom.Element pf = ds.get(0x52009230);
        if (pf != null && pf.items != null && frame < pf.items.size()) {
            Dicom.Element s = pf.items.get(frame).get(seqTag);
            if (s != null && s.items != null && !s.items.isEmpty()) return s.items.get(0);
        }
        Dicom.Element sh = ds.get(0x52009229);
        if (sh != null && sh.items != null && !sh.items.isEmpty()) {
            Dicom.Element s = sh.items.get(0).get(seqTag);
            if (s != null && s.items != null && !s.items.isEmpty()) return s.items.get(0);
        }
        return null;
    }

    /**
     * Ultrasound images rarely have Pixel Spacing; they describe each region of the screen in the Sequence of Ultrasound
     * Regions (0018,6011). The largest 2D tissue region measured in cm in both directions gives the spacing.
     */
    static void usRegion(Dicom.DataSet ds, Geo g) {
        usRegions(ds, g);
        Dicom.Element e = ds.get(0x00186011);
        if (e == null || e.items == null) return;
        double best = 0, sx0 = 0, sy0 = 0;
        boolean differ = false;
        for (Dicom.DataSet r : e.items) {
            int ux = r.getInt(0x00186024, 0), uy = r.getInt(0x00186026, 0), fmt = r.getInt(0x00186012, 1);
            if (ux != 3 || uy != 3 || (fmt != 1 && fmt != 0)) continue;   // 3 = cm; 1 = 2D tissue
            double dx = r.getDouble(0x0018602C, 0), dy = r.getDouble(0x0018602E, 0);
            if (!(dx > 0) || !(dy > 0)) continue;
            if (sx0 == 0) { sx0 = dx; sy0 = dy; }
            else if (Math.abs(dx - sx0) > 0.01 * sx0 || Math.abs(dy - sy0) > 0.01 * sy0) differ = true;
            double area = (double) (r.getInt(0x0018601C, 0) - r.getInt(0x00186018, 0)) * (r.getInt(0x0018601E, 0) - r.getInt(0x0018601A, 0));
            if (area > best || best == 0) { best = Math.max(area, 1); g.colSp = dx * 10; g.rowSp = dy * 10; g.calib = "ultrasound region"; }
        }
        // Two panes at different depths have different scales, and one scale for the whole image would measure the
        // other pane wrongly: such images measure in pixels (or with your calibration) instead.
        if (differ) { g.colSp = 0; g.rowSp = 0; g.calib = null; }
    }

    /** Every region with its own scale (see RawImage.regions), so a measurement uses the scale of the part it is on. */
    static void usRegions(Dicom.DataSet ds, Geo g) {
        Dicom.Element e = ds.get(0x00186011);
        if (e == null || e.items == null) return;
        List<double[]> l = new ArrayList<>();
        for (Dicom.DataSet r : e.items) {
            double[] q = {r.getInt(0x00186018, 0), r.getInt(0x0018601A, 0), r.getInt(0x0018601C, 0), r.getInt(0x0018601E, 0),
                    r.getInt(0x00186024, 0), r.getInt(0x00186026, 0), Math.abs(r.getDouble(0x0018602C, 0)), Math.abs(r.getDouble(0x0018602E, 0))};
            boolean tissue = r.getInt(0x00186012, 1) <= 1, noScale = !(q[6] > 0) || !(q[7] > 0);
            if (noScale && ((q[4] == 3 && q[5] == 3) || (tissue && q[4] == 0))) continue;   // a picture the file gives no scale for
            if (q[2] > q[0] && q[3] > q[1]) l.add(q);
        }
        if (!l.isEmpty()) g.regions = l.toArray(new double[0][]);
    }

    /** What the pixel values are: "HU" only where the file says or implies it, not for every image from a CT scanner. */
    static String valueUnits(Dicom.DataSet ds, Dicom.DataSet rescale) {
        String m = ds.str(0x00080060).trim(), type = rescale != null ? rescale.str(0x00281054).trim() : "";
        if (type.isEmpty()) type = ds.str(0x00281054).trim();
        type = type.toUpperCase(java.util.Locale.ROOT);
        if (m.equals("PT")) {
            String u = ds.str(0x00541001).trim().toUpperCase(java.util.Locale.ROOT);
            return u.equals("BQML") ? "Bq/ml" : u.equals("CNTS") || u.equals("PROPCNTS") ? "counts" : "";
        }
        // Dual-energy CT makes maps that aren't Hounsfield units (iodine in mg/ml, effective atomic number)
        switch (type) {
            case "HU": case "HU_MOD": return "HU";
            case "MGML": return "mg/ml";
            case "Z_EFF": return "Z eff";
            case "ED": return "10\u00b2\u00b3/ml";
            case "EDW": return "\u00d7 water";
            case "PCT": return "%";
            default:
                if (type.startsWith("HOUNSFIELD")) return "HU";
                if (!m.equals("CT") || !(type.isEmpty() || type.equals("US"))) return "";
        }
        // Not said: the standard's default for CT images is HU. A screen capture or report page filed under CT holds
        // grey levels, unless it carries a CT rescale of its own.
        String cls = ds.str(0x00080016).trim();
        boolean ct = cls.isEmpty() || cls.startsWith("1.2.840.10008.5.1.4.1.1.2");
        boolean rescaled = (rescale != null ? rescale : ds).getDouble(0x00281052, 0) < 0;
        return (ct && type.isEmpty()) || rescaled ? "HU" : "";   // "US" is "unspecified": HU when the numbers are rescaled like HU
    }

    /** Pixel size you set by measuring something of known length (mm per pixel), per series; 0 = none. */
    static double manualCalibration(String seriesUid) {
        try { return Double.parseDouble(Platform.get().prefs("insula").getString("calib_" + seriesUid, "0")); } catch (Exception e) { return 0; }
    }

    /** The series a calibration belongs to: a stack split off a mixed series has its own, else the whole series'. */
    static String calibrationKey(SliceRef s) {
        Series whole = series(s.info.seriesUid);
        if (whole != null) for (Series p : whole.parts()) if (p != whole && p.images.contains(s.info)) { if (manualCalibration(p.uid) > 0) return p.uid; break; }
        return s.info.seriesUid;
    }

    /** With your own calibration, only the parts that aren't measured in centimetres keep their scale. */
    static double[][] notMillimetres(double[][] r) {
        if (r == null) return null;
        List<double[]> l = new ArrayList<>();
        for (double[] q : r) if (q[4] != 3 || q[5] != 3) l.add(q);
        return l.isEmpty() ? null : l.toArray(new double[0][]);
    }

    static void setManualCalibration(String seriesUid, double mmPerPx) {
        Platform.get().prefs("insula").edit().putString("calib_" + seriesUid, mmPerPx > 0 ? String.valueOf(mmPerPx) : "0").apply();
        clearCache();
    }

    static Geo geoFrom(Dicom.DataSet ds, int frame, boolean enhanced) {
        Geo g = new Geo();
        g.pos = ds.getDoubles(0x00200032);
        g.orient = ds.getDoubles(0x00200037);
        double[] ps = ds.getDoubles(0x00280030);
        boolean detector = false;
        Dicom.DataSet rescale = null;
        double[] par = ds.getDoubles(0x00280034);   // Pixel Aspect Ratio: height \ width, for images with no pixel size
        if (par != null && par.length >= 2 && par[0] > 0 && par[1] > 0 && par[0] / par[1] > 0.1 && par[0] / par[1] < 10) g.pixelAspect = par[0] / par[1];
        if (ps == null) {
            // Imager Pixel Spacing is measured at the detector, which lies further from the X-ray tube than the patient,
            // so lengths at the patient are smaller by the magnification factor (often 1.1 to 1.5). Corrected when the
            // file gives the factor, otherwise labelled so a reader knows the length is at the detector plane.
            ps = ds.getDoubles(0x00181164);
            if (ps != null) {
                detector = true;
                double m = ds.getDouble(0x00181114, 0);
                if (m > 1.0 && m < 5.0) { ps = new double[]{ps[0] / m, ps.length > 1 ? ps[1] / m : ps[0] / m}; g.calib = "magnification corrected"; }
                else g.calib = "detector plane";
            }
        }
        g.thick = ds.getDouble(0x00180050, 0);
        g.slope = ds.getDouble(0x00281053, 1);
        g.intercept = ds.getDouble(0x00281052, 0);
        double[] wc = ds.getDoubles(0x00281050), ww = ds.getDoubles(0x00281051);
        if (enhanced) {
            Dicom.DataSet it = fg(ds, frame, 0x00209113);
            if (it != null) { double[] p = it.getDoubles(0x00200032); if (p != null) g.pos = p; }
            it = fg(ds, frame, 0x00209116);
            if (it != null) { double[] o = it.getDoubles(0x00200037); if (o != null) g.orient = o; }
            it = fg(ds, frame, 0x00289110);
            if (it != null) { double[] p = it.getDoubles(0x00280030); if (p != null) ps = p; double t = it.getDouble(0x00180050, Double.NaN); if (!Double.isNaN(t)) g.thick = t; }
            it = fg(ds, frame, 0x00289145);
            rescale = it;
            if (it != null) { g.slope = it.getDouble(0x00281053, g.slope); g.intercept = it.getDouble(0x00281052, g.intercept); }
            it = fg(ds, frame, 0x00289132);
            if (it != null) { double[] a = it.getDoubles(0x00281050), b = it.getDoubles(0x00281051); if (a != null) wc = a; if (b != null) ww = b; }
        }
        if (ps != null && ps.length >= 2 && ps[0] > 0 && ps[1] > 0) { g.rowSp = ps[0]; g.colSp = ps[1]; }
        else { if (detector) g.calib = null; usRegion(ds, g); }
        if (g.orient != null && g.orient.length < 6) g.orient = null;
        if (g.regions == null && ds.has(0x00186011)) usRegions(ds, g);
        g.units = valueUnits(ds, rescale);
        if (g.orient == null) {
            String[] po = ds.getStrings(0x00200020);
            if (po != null && po.length == 2 && po[0].trim().matches("[LRAPHF]{1,3}") && po[1].trim().matches("[LRAPHF]{1,3}")) g.patientOrient = new String[]{po[0].trim(), po[1].trim()};
        }
        if (wc != null && ww != null && wc.length > 0 && ww.length > 0 && ww[0] > 0) { g.wc = wc[0]; g.ww = ww[0]; }
        if (g.pos != null && g.pos.length < 3) g.pos = null;
        g.sliceLoc = ds.getDouble(0x00201041, Double.NaN);
        if (g.slope == 0) g.slope = 1;
        try { g.suv = Pet.suvFactor(ds); } catch (Exception ignored) { }
        return g;
    }

    public static final class SliceRef {
        public final ImageInfo info;
        public final int frame;
        private String key;
        SliceRef(ImageInfo i, int f) { info = i; frame = f; }
        public Geo geo() { return info.geo(frame); }
    }

    public static final class Series {
        public final String uid;
        public String desc, modality, bodyPart;
        public int number;
        public final Study study;
        public final List<ImageInfo> images = new ArrayList<>();
        public final Set<Integer> keyImages = new HashSet<>();
        private List<SliceRef> slices;

        Series(ImageInfo i, Study s) { uid = i.seriesUid; desc = i.seriesDesc; modality = i.modality; number = i.seriesNumber; bodyPart = i.bodyPart; study = s; }
        /** A part of a mixed series (see parts()). */
        Series(Series base, String uid, String suffix, List<ImageInfo> imgs) {
            this.uid = uid; desc = base.desc.isEmpty() ? suffix : base.desc + " · " + suffix; modality = base.modality; number = base.number;
            bodyPart = base.bodyPart; study = base.study; partOf = base; images.addAll(imgs);
        }
        /** The whole series this is a part of, or null. */
        public Series partOf;
        private List<Series> parts;
        synchronized void add(ImageInfo i) { images.add(i); slices = null; parts = null; }

        /**
         * The stacks to show for this series. A series that mixes localizers with the real images, several
         * orientations (a three-plane scout, or MR stacks angled at each disc), image sizes, echoes, or diffusion
         * b-values is split into one part per stack; anything else is just this series. Parts keep this series'
         * images (no files change) and get their own UIDs (this UID + "#" + a stable key), so they can be looked up.
         */
        public synchronized List<Series> parts() {
            if (parts != null) return parts;
            parts = Grouping.split(this);
            if (parts.size() > 1) synchronized (Library.class) { for (Series p : parts) seriesMap.put(p.uid, p); }
            return parts;
        }
        public synchronized List<SliceRef> slices() { if (slices == null) slices = build(); return slices; }
        synchronized void invalidate() { slices = null; }
        public String label() { return "Series " + number + (desc.isEmpty() ? "" : ": " + desc); }
        public synchronized ImageInfo first() { return images.isEmpty() ? null : images.get(0); }

        List<SliceRef> build() {
            List<SliceRef> l = new ArrayList<>();
            for (ImageInfo img : images) { if (!img.hasPixels) continue; for (int f = 0; f < img.frames; f++) l.add(new SliceRef(img, f)); }
            boolean geo = l.size() > 1;
            double[] o0 = null;
            for (SliceRef s : l) {
                Geo g = s.geo();
                if (g.pos == null || g.orient == null) { geo = false; break; }
                if (o0 == null) o0 = g.orient;
                else for (int k = 0; k < 6; k++) if (Math.abs(g.orient[k] - o0[k]) > 1e-3) { geo = false; break; }
                if (!geo) break;
            }
            Comparator<SliceRef> byInstance = new Comparator<SliceRef>() {
                public int compare(SliceRef a, SliceRef b) {
                    int c = Integer.compare(a.info.instanceNumber, b.info.instanceNumber);
                    return c != 0 ? c : Integer.compare(a.frame, b.frame);
                }
            };
            if (geo) {
                final double[] n = cross(o0);
                // slices at the same position (several phases or echoes kept together) are ordered by acquisition time
                // and then instance number, the same way every time, not by whichever import thread came first
                Collections.sort(l, new Comparator<SliceRef>() {
                    public int compare(SliceRef a, SliceRef b) {
                        int c = Double.compare(Math.round(dot(a.geo().pos, n) * 1000) / 1000.0, Math.round(dot(b.geo().pos, n) * 1000) / 1000.0);
                        if (c != 0) return c;
                        double ta = a.info.acqTime, tb = b.info.acqTime;
                        if (!Double.isNaN(ta) && !Double.isNaN(tb) && ta != tb) return Double.compare(ta, tb);
                        c = Integer.compare(a.info.instanceNumber, b.info.instanceNumber);
                        return c != 0 ? c : Integer.compare(a.frame, b.frame);
                    }
                });
                // Keep acquisition direction: if the lowest-instance slice sits at the far end, reverse.
                SliceRef firstAcq = Collections.min(l, byInstance);
                if (l.indexOf(firstAcq) > l.size() / 2) Collections.reverse(l);
            } else Collections.sort(l, byInstance);
            return l;
        }
    }

    public static final class Study {
        public final String uid;
        public String patientName, patientId, birthDate, sex, age, date, time, desc, accession, institution;
        public final List<Series> series = new ArrayList<>();
        Study(ImageInfo i) {
            uid = i.studyUid; patientName = i.patientName; patientId = i.patientId; birthDate = i.birthDate; sex = i.sex; age = i.age;
            date = i.studyDate; time = i.studyTime; desc = i.studyDesc; accession = i.accession; institution = i.institution;
        }
        // Imports add series and images under the Library lock while the study list reads these on the UI thread,
        // so they read under the same lock (briefly) instead of risking a ConcurrentModificationException.
        public String modalities() {
            LinkedHashSet<String> m = new LinkedHashSet<>();
            synchronized (Library.class) { for (Series s : series) if (!s.modality.isEmpty()) m.add(s.modality); }
            StringBuilder sb = new StringBuilder();
            for (String s : m) { if (sb.length() > 0) sb.append('/'); sb.append(s); }
            return sb.toString();
        }
        public int imageCount() { int n = 0; synchronized (Library.class) { for (Series s : series) n += s.images.size(); } return n; }
        volatile long size = -1;

        public long bytes() {
            if (size < 0) {
                List<File> fs = new ArrayList<>();
                synchronized (Library.class) { for (Series s : series) for (ImageInfo i : s.images) fs.add(i.file); }
                long b = 0;
                for (File f : fs) b += f.length();
                size = b;
            }
            return size;
        }

        /** "11Y/M" from Patient's Age, or computed from birth and study dates. */
        public String ageSex() {
            String a = age == null ? "" : age.trim();
            if (a.length() == 4 && Character.isDigit(a.charAt(0))) {
                String num = a.substring(0, 3).replaceFirst("^0+(?=\\d)", "");
                a = num + a.charAt(3);
            } else if (a.isEmpty() && birthDate.length() == 8 && date.length() == 8) {
                try {
                    int by = Integer.parseInt(birthDate.substring(0, 4)), bm = Integer.parseInt(birthDate.substring(4, 6)), bd = Integer.parseInt(birthDate.substring(6));
                    int sy = Integer.parseInt(date.substring(0, 4)), sm = Integer.parseInt(date.substring(4, 6)), sd = Integer.parseInt(date.substring(6));
                    int y = sy - by - ((sm < bm || (sm == bm && sd < bd)) ? 1 : 0);
                    if (y >= 2) a = y + "Y";
                    else { int m = (sy - by) * 12 + sm - bm - (sd < bd ? 1 : 0); a = Math.max(0, m) + "M"; }
                } catch (Exception ignored) { }
            }
            String sx = sex == null ? "" : sex.trim();
            if (a.isEmpty()) return sx;
            return sx.isEmpty() ? a : a + "/" + sx;
        }

        public String displayName(boolean teacher) {
            String n = teacher ? "Teaching case" : (patientName.isEmpty() ? "No name" : patientName.toUpperCase());
            String as = ageSex();
            String w = mixedPatients ? " (files with different patient IDs)" : "";
            return (as.isEmpty() ? n : n + " " + as) + w;
        }

        /** Set when files sharing this Study UID carry different Patient IDs: a wrong-patient risk the list shows. */
        public volatile boolean mixedPatients;

        public Series firstImageSeries() {
            for (Series s : series) if (!s.slices().isEmpty()) return s;
            return series.isEmpty() ? null : series.get(0);
        }
    }

    public interface Progress { void update(int done, int total, String msg); }

    /**
     * Library search: every word must match somewhere (patient, ID, accession, descriptions, modality, body part, date,
     * institution), so "smith ct 2024" narrows step by step.
     */
    static boolean matches(Study s, String query) {
        String q = query == null ? "" : query.trim().toLowerCase(java.util.Locale.ROOT);
        if (q.isEmpty()) return true;
        StringBuilder h = new StringBuilder();
        h.append(s.patientName).append(' ').append(s.patientId).append(' ').append(s.desc).append(' ').append(s.accession).append(' ')
                .append(s.modalities()).append(' ').append(s.date).append(' ').append(fmtDateLong(s.date));
        for (Series se : s.series) {
            h.append(' ').append(se.desc).append(' ').append(se.bodyPart);
            ImageInfo f = se.images.isEmpty() ? null : se.images.get(0);
            if (f != null && f.institution != null) h.append(' ').append(f.institution);
        }
        String hay = h.toString().toLowerCase(java.util.Locale.ROOT);
        for (String w : q.split("\\s+")) if (!hay.contains(w)) return false;
        return true;
    }

    static final String[] PERIODS = {"Any date", "Today", "Last 7 days", "Last 30 days", "Last 12 months"};

    /** Study date within the period (index into PERIODS); studies without a date only match "Any date". */
    static boolean inPeriod(Study s, int period) {
        if (period <= 0) return true;
        if (s.date == null || s.date.length() < 8) return false;
        java.util.Calendar c = java.util.Calendar.getInstance();
        int days = period == 1 ? 0 : period == 2 ? 6 : period == 3 ? 29 : 364;
        c.add(java.util.Calendar.DAY_OF_YEAR, -days);
        String from = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.ROOT).format(c.getTime());
        return s.date.substring(0, 8).compareTo(from) >= 0;
    }

    /** Modalities present in the library, for a filter list. */
    static List<String> modalitiesInLibrary() {
        java.util.TreeSet<String> m = new java.util.TreeSet<>();
        synchronized (Library.class) { for (Study s : studies) for (Series se : s.series) if (se.modality != null && !se.modality.isEmpty()) m.add(se.modality); }
        return new ArrayList<>(m);
    }

    static boolean hasModality(Study s, String mod) {
        if (mod == null || mod.isEmpty()) return true;
        for (Series se : s.series) if (mod.equalsIgnoreCase(se.modality)) return true;
        return false;
    }

    public static final List<Study> studies = new ArrayList<>();
    static final Map<String, Study> studyMap = new HashMap<>();
    static final Map<String, Series> seriesMap = new HashMap<>();
    static final Map<String, ImageInfo> bySop = new HashMap<>();
    public static File dir, exportDir;
    public static volatile boolean scanned;

    /** @param files the app's private data folder; @param cache a folder for temporary exports. */
    public static void init(File files, File cache) {
        dir = new File(files, "library");
        dir.mkdirs();
        exportDir = new File(cache, "exports");
        exportDir.mkdirs();
        // Exports (PDFs with names, study sets, disc copies, videos) are written here before they are saved or shared.
        // A share hands another app a link to the file for a short while; anything older is left over and removed.
        sweepExports(10 * 60 * 1000L);
        finishPendingDeletes();
        maxCache = Runtime.getRuntime().maxMemory() / 4;
        AnnStore.init(files);
    }

    public static synchronized List<Series> allSeries() {
        List<Series> l = new ArrayList<>();
        for (Study s : studies) l.addAll(s.series);
        return l;
    }

    public static Series series(String uid) {
        Series s;
        synchronized (Library.class) { s = seriesMap.get(uid); }
        if (s == null && uid != null && uid.indexOf('#') > 0) {
            Series base;
            synchronized (Library.class) { base = seriesMap.get(uid.substring(0, uid.indexOf('#'))); }
            if (base != null) for (Series p : base.parts()) if (p.uid.equals(uid)) return p;
        }
        return s;
    }

    /** The series of a study as stacks to show: mixed series are split into their parts. */
    public static List<Series> displaySeries(Study st) {
        List<Series> out = new ArrayList<>();
        List<Series> all;
        synchronized (Library.class) { all = new ArrayList<>(st.series); }
        for (Series se : all) out.addAll(se.parts());
        return out;
    }

    /** Reads the library at start-up, several files at a time (header only, unless the header is very long). */
    /** Where the start-up index lives (next to the library folder). */
    static File indexFile() { return dir == null ? null : new File(dir.getParentFile(), "library.idx"); }

    static final Object SCAN_LOCK = new Object();

    /** Scans once per process, whoever asks first (the study list, or a viewer reopened after the app was closed). */
    public static void ensureScanned(Progress p) {
        synchronized (SCAN_LOCK) { if (!scanned) scan(p); }
    }

    public static void scan(final Progress p) {
        File[] all = dir.listFiles();
        final File[] fs = all == null ? new File[0] : all;
        final Map<String, LibIndex.Entry> old = LibIndex.load(indexFile());
        final Map<String, LibIndex.Entry> fresh = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.atomic.AtomicInteger next = new java.util.concurrent.atomic.AtomicInteger(), done = new java.util.concurrent.atomic.AtomicInteger(), reread = new java.util.concurrent.atomic.AtomicInteger();
        int threads = Math.max(1, Math.min(8, Runtime.getRuntime().availableProcessors()));
        if (fs.length < 64) threads = 1;
        Thread[] ts = new Thread[threads];
        for (int t = 0; t < threads; t++) {
            ts[t] = new Thread(new Runnable() {
                public void run() {
                    int i;
                    while ((i = next.getAndIncrement()) < fs.length) {
                        File f = fs[i];
                        if (f.getName().endsWith(".dcm")) {
                            try {
                                Dicom.DataSet ds = null;
                                long len = f.length(), mt = f.lastModified();
                                LibIndex.Entry ie = old.get(f.getName());
                                if (ie != null && ie.len == len && ie.mtime == mt) {
                                    try { ds = Dicom.parse(ie.head); } catch (Throwable x) { ds = null; }
                                    if (ds != null) fresh.put(f.getName(), ie);
                                }
                                if (ds == null) {
                                    reread.incrementAndGet();
                                    try {
                                        ds = Dicom.parse(readHead(f, 262144));
                                        if (!ds.has(Dicom.PIXEL_DATA) && len > 262144) ds = null;
                                    } catch (Throwable x) { ds = null; }
                                    if (ds == null) ds = Dicom.parse(readFile(f));
                                    byte[] head = LibIndex.trim(ds);
                                    if (head == null && len <= (1 << 20)) head = readFile(f);   // deflated: keep small files whole
                                    if (head != null) { LibIndex.Entry ne = new LibIndex.Entry(); ne.len = len; ne.mtime = mt; ne.head = head; fresh.put(f.getName(), ne); }
                                }
                                ImageInfo info = ImageInfo.from(f, ds);
                                // a file with no SOP Instance UID was given one from its contents when it was imported,
                                // which is its file name: use it again, so its measurements and key image are found
                                if (info.sopUid.isEmpty()) info.sopUid = f.getName().substring(0, f.getName().length() - 4);
                                add(info);
                            } catch (Throwable ignored) { }
                        }
                        int d = done.incrementAndGet();
                        if (p != null && (d % 50 == 0 || d == fs.length)) p.update(d, fs.length, "Loading library");
                    }
                }
            }, "insula-scan-" + t);
            ts[t].start();
        }
        for (Thread t : ts) { try { t.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }
        if (reread.get() > 0 || fresh.size() != old.size()) LibIndex.save(indexFile(), fresh);
        lastScanReread = reread.get();
        scanned = true;
    }

    /** Files read from disk (not from the index) in the last scan; for tests. */
    static int lastScanReread;

    static synchronized boolean add(ImageInfo info) {
        if (!info.sopUid.isEmpty() && bySop.containsKey(info.sopUid)) return false;
        bySop.put(info.sopUid, info);
        Study st = studyMap.get(info.studyUid);
        if (st == null) { st = new Study(info); studyMap.put(st.uid, st); studies.add(st); }
        else if (!st.patientId.trim().equalsIgnoreCase(info.patientId.trim())) st.mixedPatients = true;
        Series se = seriesMap.get(info.seriesUid);
        if (se == null) {
            se = new Series(info, st);
            seriesMap.put(se.uid, se);
            st.series.add(se);
            Collections.sort(st.series, new Comparator<Series>() { public int compare(Series a, Series b) { return Integer.compare(a.number, b.number); } });
        }
        se.add(info);
        st.size = -1;
        return true;
    }

    /** Counts into a stats array shared by several import threads. */
    static void bump(int[] stats, int k) { synchronized (stats) { stats[k]++; } }

    /** SOP UIDs being written right now, so two threads importing the same image don't write the same file. */
    static final Set<String> importing = new HashSet<>();

    /** Reserves a SOP UID for import; false if it is already in the library or being imported. */
    static boolean claim(String sop) {
        synchronized (Library.class) {
            if (bySop.containsKey(sop) || importing.contains(sop)) return false;
            importing.add(sop);
            return true;
        }
    }

    static void release(String sop) { synchronized (Library.class) { importing.remove(sop); } }

    /** Checks a parsed object before import; returns its SOP UID, or null (and counts why) if it isn't importable. */
    static String importable(Dicom.DataSet ds, int[] stats, int hash) {
        if (!ds.looksValid()) { bump(stats, 1); return null; }
        String cls = ds.getString(0x00020002);
        if (cls == null) cls = ds.getString(0x00080016);
        if ("1.2.840.10008.1.3.10".equals(cls)) { bump(stats, 1); return null; } // DICOMDIR: referenced files are imported directly
        String sop = ds.getString(0x00080018);
        if (sop == null || sop.isEmpty()) sop = "noid-" + Integer.toHexString(hash);
        return sop;
    }

    /** stats: [0]=imported, [1]=skipped (not DICOM / unreadable), [2]=duplicates. Safe to call from several threads. */
    public static ImageInfo importBytes(byte[] d, int[] stats) {
        Dicom.DataSet ds;
        try { ds = Dicom.parse(d); } catch (Throwable t) { bump(stats, 1); return null; }
        String sop = importable(ds, stats, Arrays.hashCode(d));
        if (sop == null) return null;
        if (!claim(sop)) { bump(stats, 2); return null; }
        try {
            File f = new File(dir, safe(sop) + ".dcm");
            try {
                FileOutputStream fo = new FileOutputStream(f);
                fo.write(d);
                fo.close();
            } catch (IOException e) { bump(stats, 1); return null; }
            ImageInfo info = ImageInfo.from(f, ds);
            if (info.sopUid.isEmpty()) info.sopUid = sop;
            if (add(info)) bump(stats, 0); else bump(stats, 2);
            return info;
        } finally { release(sop); }
    }

    /**
     * Imports one file from disk. Reads only its header to identify it, then copies the file into the library without
     * holding it in memory: much faster than reading and writing whole files. ZIPs and study sets go through
     * importStream. Safe to call from several threads.
     */
    public static ImageInfo importFile(File src, int[] stats, List<byte[]> manifests) throws IOException {
        long len = src.length();
        byte[] head = readHead(src, 262144);
        if (head.length >= 4 && head[0] == 'P' && head[1] == 'K' && head[2] == 3 && head[3] == 4) {
            try (InputStream in = new FileInputStream(src)) { importStream(in, stats, null, manifests); }
            return null;
        }
        if (!looksDicom(head, head.length)) { bump(stats, 1); return null; }
        Dicom.DataSet ds = null;
        try {
            ds = Dicom.parse(head);
            if (!ds.has(Dicom.PIXEL_DATA) && len > head.length) ds = null;   // header longer than 256 KB
        } catch (Throwable t) { ds = null; }
        if (ds == null) {
            byte[] all = readFile(src);
            return importBytes(all, stats);
        }
        String sop = importable(ds, stats, Arrays.hashCode(head) * 31 + (int) len);
        if (sop == null) return null;
        if (!claim(sop)) { bump(stats, 2); return null; }
        try {
            File f = new File(dir, safe(sop) + ".dcm");
            try (FileInputStream in = new FileInputStream(src); FileOutputStream out = new FileOutputStream(f)) {
                java.nio.channels.FileChannel ic = in.getChannel(), oc = out.getChannel();
                long pos = 0;
                while (pos < len) { long n = ic.transferTo(pos, len - pos, oc); if (n <= 0) break; pos += n; }
                if (pos < len) throw new IOException("Copy stopped early");
            } catch (IOException e) { f.delete(); bump(stats, 1); return null; }
            ImageInfo info = ImageInfo.from(f, ds);
            if (info.sopUid.isEmpty()) info.sopUid = sop;
            if (add(info)) bump(stats, 0); else bump(stats, 2);
            return info;
        } finally { release(sop); }
    }

    public static void importStream(InputStream in, int[] stats, Progress p) throws IOException { importStream(in, stats, p, null); }

    /** @param manifests receives the contents of any study-set manifest found inside a ZIP. */
    public static void importStream(InputStream in, int[] stats, Progress p, List<byte[]> manifests) throws IOException {
        BufferedInputStream b = new BufferedInputStream(in, 65536);
        b.mark(256);
        byte[] head = new byte[132];
        int r = readFully(b, head);
        b.reset();
        if (r >= 4 && head[0] == 'P' && head[1] == 'K' && head[2] == 3 && head[3] == 4) {
            ZipInputStream z = new ZipInputStream(b);
            ZipEntry e;
            int n = 0;
            while ((e = z.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                if (e.getSize() > maxEntry()) { bump(stats, 1); continue; }
                String nm = e.getName();
                if (nm.endsWith(Backup.SET_MANIFEST)) { byte[] mf = readAll(z, 64L << 20); if (manifests != null && mf != null) manifests.add(mf); continue; }
                // the size in a ZIP's header is often missing (-1), so the limit is applied while reading: a small
                // "zip bomb" or one huge entry is skipped, not allowed to run the app out of memory
                byte[] d = readAll(z, maxEntry());
                if (d == null) { bump(stats, 1); continue; }
                if (looksDicom(d, d.length)) importBytes(d, stats); else bump(stats, 1);
                n++;
                if (p != null && n % 5 == 0) p.update(stats[0], -1, "Importing ZIP");
            }
            return;
        }
        if (!looksDicom(head, r)) { bump(stats, 1); return; }
        byte[] d = readAll(b, maxEntry());
        if (d == null) { bump(stats, 1); return; }
        importBytes(d, stats);
    }

    static boolean looksDicom(byte[] h, int n) {
        if (n >= 132 && h[128] == 'D' && h[129] == 'I' && h[130] == 'C' && h[131] == 'M') return true;
        if (n < 8) return false;
        int g = (h[0] & 255) | ((h[1] & 255) << 8);
        return g == 0x0002 || g == 0x0008 || g == 0x0010 || g == 0x0018 || g == 0x0020 || g == 0x0028;
    }

    static String safe(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length() && sb.length() < 120; i++) {
            char c = s.charAt(i);
            sb.append((c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '.' || c == '-' ? c : '_');
        }
        return sb.toString();
    }

    public static synchronized void deleteSeries(Series se) {
        for (ImageInfo i : new ArrayList<>(se.images)) { del(i.file); bySop.remove(i.sopUid); AnnStore.removeSop(i.sopUid); }
        seriesMap.remove(se.uid);
        se.study.series.remove(se);
        if (se.study.series.isEmpty()) { studies.remove(se.study); studyMap.remove(se.study.uid); }
        thumbs.remove(se.uid);
        clearCache();
    }

    /** Deletes one object, for example a saved 3D state; its series and study go too if they become empty. */
    public static synchronized void deleteImage(ImageInfo i) {
        del(i.file);
        bySop.remove(i.sopUid);
        AnnStore.removeSop(i.sopUid);
        for (Study st : new ArrayList<>(studies)) for (Series se : new ArrayList<>(st.series)) {
            if (!se.images.remove(i)) continue;
            se.invalidate();
            if (se.images.isEmpty()) {
                seriesMap.remove(se.uid);
                st.series.remove(se);
                if (st.series.isEmpty()) { studies.remove(st); studyMap.remove(st.uid); }
            }
        }
        clearCache();
    }

    public static synchronized void deleteStudy(Study st) {
        for (Series se : new ArrayList<>(st.series)) deleteSeries(se);
    }

    public static synchronized void deleteAll() {
        for (Study st : new ArrayList<>(studies)) deleteStudy(st);
        File[] fs = dir.listFiles();
        if (fs != null) for (File f : fs) deleteTree(f);
        // everything else that names a patient or a study: exports waiting in the cache, DICOM receive folders,
        // the transfer history (titles carry patient names), albums, sources, saved windows and calibrations
        sweepExports(0);
        if (exportDir != null) { deleteTree(new File(exportDir.getParentFile(), "dimse-rx")); deleteTree(new File(exportDir.getParentFile(), "dimse-scp")); }
        Store.forgetStudies(null);
        AnnStore.clearAll();
        clearCache();
        thumbs.clear();
    }

    /**
     * Deletes a library file. On Windows a file another program (or a preview still decoding it) has open can't be
     * deleted yet; it is listed and deleted at the next start, before the library is read, so it can't come back.
     */
    static void del(File f) {
        if (f.delete() || !f.exists()) return;
        f.deleteOnExit();
        try {
            java.io.FileOutputStream o = new java.io.FileOutputStream(new File(dir.getParentFile(), "pending-deletes.txt"), true);
            try { o.write((f.getAbsolutePath() + "\n").getBytes("UTF-8")); } finally { o.close(); }
        } catch (IOException ignored) { }
    }

    /** Finishes deletions that couldn't be done last time. */
    static void finishPendingDeletes() {
        File l = new File(dir.getParentFile(), "pending-deletes.txt");
        if (!l.isFile()) return;
        try {
            String root = dir.getCanonicalPath() + File.separator;
            for (String p : new String(readFile(l), "UTF-8").split("\n")) {
                File f = new File(p.trim());
                if (!p.trim().isEmpty() && f.getCanonicalPath().startsWith(root)) f.delete();   // only inside the library
            }
        } catch (IOException ignored) { }
        l.delete();
    }

    /** Deletes exports older than maxAgeMs (0: all of them). */
    public static void sweepExports(long maxAgeMs) {
        if (exportDir == null) return;
        File[] fs = exportDir.listFiles();
        if (fs == null) return;
        long now = System.currentTimeMillis();
        for (File f : fs) if (maxAgeMs <= 0 || now - f.lastModified() > maxAgeMs) deleteTree(f);
    }

    /** Deletes a file, or a folder and everything in it (never following links out of it). */
    public static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        try {
            if (f.isDirectory() && f.getCanonicalPath().equals(f.getAbsolutePath())) {
                File[] k = f.listFiles();
                if (k != null) for (File c : k) deleteTree(c);
            }
        } catch (java.io.IOException ignored) { }
        f.delete();
    }

    // ---- Frame cache ----
    static final LinkedHashMap<String, RawImage> cache = new LinkedHashMap<>(64, 0.75f, true);
    static long cacheBytes, maxCache = 64L * 1024 * 1024;
    static final LinkedHashMap<String, Dicom.DataSet> parsed = new LinkedHashMap<>(4, 0.75f, true);
    static final java.util.concurrent.ConcurrentHashMap<String, Object> LOCKS = new java.util.concurrent.ConcurrentHashMap<>();

    /** Background threads that never keep the process alive on their own. */
    static java.util.concurrent.ThreadFactory daemon(final String name) { return daemon(name, Thread.NORM_PRIORITY); }

    static java.util.concurrent.ThreadFactory daemon(final String name, final int priority) {
        return new java.util.concurrent.ThreadFactory() {
            public Thread newThread(Runnable r) { Thread t = new Thread(r, name); t.setDaemon(true); t.setPriority(priority); return t; }
        };
    }

    static final int PREFETCH_THREADS = Math.max(1, Math.min(3, Runtime.getRuntime().availableProcessors() - 1));
    static final ExecutorService EX = Executors.newFixedThreadPool(PREFETCH_THREADS, daemon("insula-prefetch", Thread.NORM_PRIORITY - 2));
    /** Decodes the slice the user is waiting for, ahead of any prefetching. */
    static final ExecutorService UI_DECODE = Executors.newSingleThreadExecutor(daemon("insula-decode", Thread.NORM_PRIORITY + 1));
    static final ExecutorService THUMB = Executors.newSingleThreadExecutor(daemon("insula-thumbs"));
    static volatile int gen;
    /** Series thumbnails, the most recently used 300 (about 100 KB each), so scrolling a big library can't fill memory. */
    static final Map<String, Object> thumbs = Collections.synchronizedMap(new LinkedHashMap<String, Object>(64, 0.75f, true) {
        protected boolean removeEldestEntry(Map.Entry<String, Object> e) { return size() > 300; }
    });
    /** Callers waiting for a thumbnail that's being made (each is told when it's ready, not only the first). */
    static final Map<String, List<ThumbCallback>> thumbWaiters = new HashMap<>();
    /** Series whose thumbnail failed, and when: tried again after a minute rather than never. */
    static final Map<String, Long> thumbFailed = Collections.synchronizedMap(new HashMap<String, Long>());

    /**
     * Memory budget for one large job (an MPR or 3D volume) that wants about want bytes: what is free now, at most
     * half the heap. When that's too little, the image cache is dropped first (it refills as images are viewed).
     * Keeps big stacks from running the phone or computer out of memory while other images are cached.
     */
    public static long bigJobBudget(long want) {
        Runtime r = Runtime.getRuntime();
        long max = r.maxMemory();
        long free = max - (r.totalMemory() - r.freeMemory());
        if (free < want + max / 8) { clearCache(); System.gc(); free = max - (r.totalMemory() - r.freeMemory()); }
        return Math.max(16L << 20, Math.min(max / 2, (long) (free * 0.75)));
    }

    public static void clearCache() {
        synchronized (cache) { cache.clear(); cacheBytes = 0; }
        synchronized (parsed) { parsed.clear(); }
    }

    /** Built once per slice: it is asked for on every step through a series. */
    static String key(SliceRef s) {
        String k = s.key;
        if (k == null) s.key = k = s.info.file.getAbsolutePath() + "#" + s.frame;
        return k;
    }

    static Object lockFor(String k) {
        Object n = new Object(), e = LOCKS.putIfAbsent(k, n);
        return e != null ? e : n;
    }

    /** Parsed files, kept briefly so multi-frame files aren't re-read for every frame. */
    public static Dicom.DataSet parsedFile(File f) throws Exception {
        String p = f.getAbsolutePath();
        synchronized (parsed) { Dicom.DataSet ds = parsed.get(p); if (ds != null) return ds; }
        Object lock = lockFor("file:" + p);
        try {
            synchronized (lock) {
                synchronized (parsed) { Dicom.DataSet ds = parsed.get(p); if (ds != null) return ds; }
                Dicom.DataSet ds = Dicom.parse(readFile(f));
                synchronized (parsed) {
                    parsed.put(p, ds);
                    while (parsed.size() > 3) { String k = parsed.keySet().iterator().next(); parsed.remove(k); }
                }
                return ds;
            }
        } finally { LOCKS.remove("file:" + p, lock); }
    }

    /** The decoded frame if it's already in memory, without blocking. */
    public static RawImage peek(SliceRef s) {
        synchronized (cache) { return cache.get(key(s)); }
    }

    /** Decodes a frame (or returns it from the cache). Different frames decode in parallel; the same frame only once. */
    public static RawImage load(SliceRef s) throws Exception {
        String k = key(s);
        RawImage c = peek(s);
        if (c != null) return c;
        Object lock = lockFor(k);
        try {
            synchronized (lock) {
                c = peek(s);
                if (c != null) return c;
                RawImage r;
                Dicom.DataSet ds;
                try {
                    ds = s.info.frames > 1 ? parsedFile(s.info.file) : Dicom.parse(readFile(s.info.file));
                    r = PixelDecoder.decode(ds, s.frame);
                    if (r.overlay == null && Overlays.has(ds)) { try { r.overlay = Overlays.mask(ds, s.frame, r.w, r.h, null); } catch (Exception ignored) { } }
                } catch (OutOfMemoryError oom) {
                    clearCache();
                    throw new Exception("Not enough memory to decode this image.");
                }
                Geo g = s.geo();
                r.slope = g.slope; r.intercept = g.intercept; r.rowSp = g.rowSp; r.colSp = g.colSp;
                r.calib = g.calib;
                r.pixelAspect = g.pixelAspect;
                r.regions = g.regions;
                r.patientOrient = g.patientOrient;
                double manual = manualCalibration(calibrationKey(s));
                if (manual > 0) { double ratio = r.aspect(); r.colSp = manual; r.rowSp = manual * ratio; r.calib = "your calibration"; r.regions = notMillimetres(g.regions); }
                r.wc = g.wc; r.ww = g.ww;
                r.units = g.units;
                r.suv = g.suv;
                r.computeRange();
                try { GrayLut.readDisplay(ds, s.frame, r); } catch (Exception ignored) { }   // a damaged LUT falls back to the window
                synchronized (cache) {
                    cache.put(k, r);
                    cacheBytes += r.bytes();
                    while (cacheBytes > maxCache && cache.size() > 1) {
                        String first = cache.keySet().iterator().next();
                        RawImage old = cache.remove(first);
                        if (old != null) cacheBytes -= old.bytes();
                    }
                }
                return r;
            }
        } finally { LOCKS.remove(k, lock); }
    }

    public interface Done { void done(RawImage r, Throwable err); }

    /** A request that may have been superseded (the user scrolled on) before its turn came. */
    public interface Wanted { boolean wanted(); }

    /** Decodes on the dedicated decode thread and reports back (on that thread). */
    public static void loadAsync(final SliceRef s, final Done cb) {
        UI_DECODE.submit(new Runnable() {
            public void run() {
                // Skip slices the user has already scrolled past; only the one on screen matters.
                if (cb instanceof Wanted && !((Wanted) cb).wanted()) return;
                RawImage r = null;
                Throwable err = null;
                try { r = load(s); } catch (Throwable t) { err = t; }
                cb.done(r, err);
            }
        });
    }

    /**
     * Warms the cache around the current slice: first ahead in the scrolling direction, then behind, then (if the
     * series fits comfortably in memory) the rest of the series, nearest first. A newer call cancels older work.
     */
    public static void prefetch(List<SliceRef> list, int center, int dir) { prefetch(list, center, dir, false); }

    /** wrap: the stack is playing in a loop, so past its last slice comes the first again. */
    public static void prefetch(List<SliceRef> list, int center, int dir, boolean wrap) {
        final int g = ++gen;
        int n = list.size();
        if (n <= 1) return;
        SliceRef any = list.get(Math.max(0, Math.min(center, n - 1)));
        long frame = Math.max(1, (long) Math.max(1, any.info.rows) * Math.max(1, any.info.cols) * 4 + 64);
        int budget = (int) Math.max(8, Math.min(n, (maxCache * 6 / 10) / frame));
        int ahead = Math.min(budget, 16), behind = Math.min(budget, 6), d = dir >= 0 ? 1 : -1, c = 0;
        int[] order = new int[2 * n + ahead + behind];
        for (int k = 1; k <= ahead; k++) {
            order[c++] = wrap ? (((center + d * k) % n) + n) % n : center + d * k;
            if (k <= behind) order[c++] = center - d * k;
        }
        if (budget >= n) {
            for (int k = behind + 1; k <= ahead && k < n; k++) order[c++] = center - d * k;
            for (int k = ahead + 1; k < n; k++) { order[c++] = center + d * k; order[c++] = center - d * k; }
        }
        // One job per thread, each taking the next slice when it's free. (A job per slice queued hundreds of them on
        // every step through a long series.)
        Runnable w = new Warm(list, java.util.Arrays.copyOf(order, c), g);
        for (int i = 0; i < PREFETCH_THREADS; i++) EX.submit(w);
    }

    /** Decodes the listed slices that aren't in memory yet, in order, shared between the prefetch threads. */
    static final class Warm implements Runnable {
        final List<SliceRef> list;
        final int[] order;
        final int g;
        final java.util.concurrent.atomic.AtomicInteger next = new java.util.concurrent.atomic.AtomicInteger();

        Warm(List<SliceRef> list, int[] order, int g) { this.list = list; this.order = order; this.g = g; }

        public void run() {
            int i;
            while (gen == g && (i = next.getAndIncrement()) < order.length) {
                if (order[i] < 0 || order[i] >= list.size()) continue;
                SliceRef s = list.get(order[i]);
                if (peek(s) != null) continue;
                try { load(s); } catch (Throwable ignored) { }
            }
        }
    }

    public static void prefetch(List<SliceRef> list, int center) { prefetch(list, center, 1); }

    public interface ThumbCallback { void done(); }

    /** The series thumbnail as a platform image (Android Bitmap or desktop BufferedImage), or null while it's made. */
    public static Object thumbnail(final Series se, final ThumbCallback cb) {
        Object b = thumbs.get(se.uid);
        if (b != null) return b;
        Long failed = thumbFailed.get(se.uid);
        if (failed != null && System.currentTimeMillis() - failed < 60000) return null;
        synchronized (thumbWaiters) {
            List<ThumbCallback> w = thumbWaiters.get(se.uid);
            if (w != null) { if (cb != null) w.add(cb); return null; }   // already being made: told when it's ready
            w = new ArrayList<>();
            if (cb != null) w.add(cb);
            thumbWaiters.put(se.uid, w);
        }
        THUMB.submit(new Runnable() {
            public void run() {
                try {
                    List<SliceRef> sl = se.slices();
                    if (sl.isEmpty()) { thumbFailed.put(se.uid, System.currentTimeMillis()); return; }
                    RawImage r = load(sl.get(sl.size() / 2));
                    int[] wh = new int[2];
                    int[] px = r.thumbPixels(160, wh);
                    thumbs.put(se.uid, Platform.get().makeImage(px, wh[0], wh[1]));
                    thumbFailed.remove(se.uid);
                } catch (Throwable t) { thumbFailed.put(se.uid, System.currentTimeMillis()); }
                finally {
                    List<ThumbCallback> w;
                    synchronized (thumbWaiters) { w = thumbWaiters.remove(se.uid); }
                    if (w != null && thumbs.get(se.uid) != null) for (ThumbCallback c : w) { try { c.done(); } catch (Throwable ignored) { } }
                }
            }
        });
        return null;
    }

    // ---- IO helpers ----
    public static byte[] readFile(File f) throws IOException {
        FileInputStream in = new FileInputStream(f);
        try {
            long len = f.length();
            if (len > Integer.MAX_VALUE - 16) throw new IOException("File too large");
            byte[] d = new byte[(int) len];
            int o = 0;
            while (o < d.length) { int n = in.read(d, o, d.length - o); if (n < 0) break; o += n; }
            return d;
        } finally { in.close(); }
    }

    static byte[] readHead(File f, int max) throws IOException {
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] d = new byte[(int) Math.min(max, f.length())];
            int o = 0;
            while (o < d.length) { int n = in.read(d, o, d.length - o); if (n < 0) break; o += n; }
            return d;
        } finally { in.close(); }
    }

    /** The largest single file read into memory on import: a third of the memory Java may use, at most 1 GB. */
    static long maxEntry() { return Math.min(1L << 30, Runtime.getRuntime().maxMemory() / 3); }

    /** Reads at most max bytes; returns null (and stops reading) when there are more. */
    public static byte[] readAll(InputStream in, long max) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream(1 << 16);
        byte[] b = new byte[1 << 16];
        int n;
        long total = 0;
        while ((n = in.read(b)) > 0) {
            total += n;
            if (total > max) return null;
            bo.write(b, 0, n);
        }
        return bo.toByteArray();
    }

    /** Like readAll(in, max), but a longer stream is an error (a server answer that big is broken or hostile). */
    public static byte[] readCapped(InputStream in, long max) throws IOException {
        byte[] d = readAll(in, max);
        if (d == null) throw new IOException("The server's answer was larger than " + (max >> 20) + " MB.");
        return d;
    }

    public static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream(1 << 16);
        byte[] b = new byte[1 << 16];
        int n;
        while ((n = in.read(b)) > 0) bo.write(b, 0, n);
        return bo.toByteArray();
    }

    static int readFully(InputStream in, byte[] b) throws IOException {
        int o = 0;
        while (o < b.length) { int n = in.read(b, o, b.length - o); if (n < 0) break; o += n; }
        return o;
    }

    // ---- vector math ----
    public static double[] cross(double[] o) {
        return new double[]{o[1] * o[5] - o[2] * o[4], o[2] * o[3] - o[0] * o[5], o[0] * o[4] - o[1] * o[3]};
    }
    public static double dot(double[] a, double[] b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }

    public static String fmtDate(String d) {
        if (d == null || d.length() != 8) return d == null ? "" : d;
        return d.substring(0, 4) + "-" + d.substring(4, 6) + "-" + d.substring(6, 8);
    }
    public static String fmtDateLong(String d) {
        if (d == null || d.length() != 8) return d == null ? "" : d;
        try {
            java.util.Date dt = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.ROOT).parse(d);
            return new java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.getDefault()).format(dt);
        } catch (Exception e) { return fmtDate(d); }
    }

    public static String fmtSize(long b) {
        if (b >= 1024L * 1024 * 1024) return String.format(java.util.Locale.ROOT, "%.1f GB", b / 1073741824.0);
        if (b >= 1024L * 1024) return Math.round(b / 1048576.0) + " MB";
        return Math.max(1, Math.round(b / 1024.0)) + " KB";
    }

    public static synchronized Study study(String uid) { return studyMap.get(uid); }

    public static String fmtTime(String t) {
        if (t == null || t.length() < 4) return "";
        return t.substring(0, 2) + ":" + t.substring(2, 4);
    }
}
