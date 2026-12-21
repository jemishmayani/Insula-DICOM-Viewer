/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

/**
 * PET standardized uptake value, body weight (SUVbw): activity concentration (Bq/ml) × patient weight (g) ÷ injected
 * dose (Bq), with the dose decayed from injection to the series start when the images are decay-corrected to START
 * (the usual case), as in the QIBA / Vendor-neutral SUV definition. Returns the factor that turns stored values into
 * SUV, or 0 when the file lacks what's needed (units not BQML, no weight, dose, half-life, or times).
 */
final class Pet {
    private Pet() { }

    static double suvFactor(Dicom.DataSet ds) {
        if (!"PT".equals(ds.str(0x00080060).trim())) return 0;
        String units = ds.str(0x00541001).trim().toUpperCase(java.util.Locale.ROOT);
        if (!units.equals("BQML")) return 0;
        double kg = ds.getDouble(0x00101030, 0);
        Dicom.DataSet rp = ds.item(0x00540016, 0);
        if (!(kg > 0) || rp == null) return 0;
        double dose = rp.getDouble(0x00181074, 0), half = rp.getDouble(0x00181075, 0);
        if (!(dose > 0) || !(half > 0)) return 0;
        String corr = ds.str(0x00541102).trim().toUpperCase(java.util.Locale.ROOT);
        double decay = 1;
        if (corr.isEmpty() || corr.equals("START")) {
            // Compare like with like: full date-times only when both have one, otherwise times of day. Most files
            // give the injection as a time only, and comparing that with the series' date and time gave no SUV at all.
            String injDT = rp.str(0x00181078).trim(), injT = rp.str(0x00181072).trim();
            String stDT = (ds.str(0x00080021) + ds.str(0x00080031)).trim(), stT = ds.str(0x00080031).trim();
            boolean dates = hasDate(injDT) && hasDate(stDT);
            double inj = dates ? seconds(injDT, injT) : seconds("", injT.isEmpty() && injDT.length() > 8 ? injDT.substring(8) : injT);
            double start = dates ? seconds(stDT, stT) : seconds("", stT);
            if (Double.isNaN(inj) || Double.isNaN(start)) return 0;
            double dt = start - inj;
            if (dt < -12 * 3600) dt += 24 * 3600;   // injection the evening before a scan after midnight (times only)
            if (dt < 0 || dt > 24 * 3600) return 0;
            decay = Math.pow(2, -dt / half);
        } else if (!corr.equals("ADMIN")) return 0;
        return kg * 1000 / (dose * decay);
    }

    static boolean hasDate(String dt) { return dt != null && dt.length() >= 14 && dt.substring(0, 8).matches("\\d{8}"); }

    /** Seconds from a DICOM DateTime (YYYYMMDDHHMMSS.F), or from a Time (HHMMSS.F) when the date is missing; NaN if neither. */
    static double seconds(String dateTime, String time) {
        String dt = dateTime == null ? "" : dateTime.trim();
        if (dt.length() >= 14 && dt.substring(0, 8).matches("\\d{8}")) {
            try {
                java.util.Calendar c = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
                c.clear();
                c.set(Integer.parseInt(dt.substring(0, 4)), Integer.parseInt(dt.substring(4, 6)) - 1, Integer.parseInt(dt.substring(6, 8)));
                return c.getTimeInMillis() / 1000.0 + tod(dt.substring(8));
            } catch (Exception ignored) { }
        }
        String t = time == null ? "" : time.trim();
        if (t.length() >= 4) { double s = tod(t); return Double.isNaN(s) ? s : s; }
        return Double.NaN;
    }

    static double tod(String t) {
        t = t.replace(":", "");
        int plus = Math.max(t.indexOf('+'), t.indexOf('-'));
        if (plus > 0) t = t.substring(0, plus);
        try {
            int h = Integer.parseInt(t.substring(0, 2)), m = Integer.parseInt(t.substring(2, 4));
            double s = t.length() > 4 ? Double.parseDouble(t.substring(4)) : 0;
            return h * 3600 + m * 60 + s;
        } catch (Exception e) { return Double.NaN; }
    }
}
