/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.util.ArrayList;
import java.util.List;

/**
 * Cuts a video elementary stream (start-code delimited: H.264, HEVC, MPEG-2) into decoder input units: parameter
 * sets on their own (codec configuration), then one unit per picture, as hardware decoders expect.
 */
public final class VideoUnits {
    private VideoUnits() { }

    /** Start offsets of the start codes (00 00 01, or 00 00 00 01). */
    static List<Integer> starts(byte[] b) {
        List<Integer> s = new ArrayList<>();
        for (int i = 0; i + 3 <= b.length; i++) {
            if (b[i] == 0 && b[i + 1] == 0 && b[i + 2] == 1) { s.add(i > 0 && b[i - 1] == 0 ? i - 1 : i); i += 2; }
        }
        return s;
    }

    /** NAL / start-code type of the unit at offset o (after its start code). */
    static int type(byte[] b, int o, String fmt) {
        int p = o;
        while (p < b.length && b[p] == 0) p++;
        p++;   // the 01
        if (p >= b.length) return -1;
        if (fmt.equals("h264")) return b[p] & 31;
        if (fmt.equals("hevc")) return (b[p] >> 1) & 63;
        return b[p] & 255;   // MPEG-2 start code value
    }

    static int payload(byte[] b, int o) { int p = o; while (p < b.length && b[p] == 0) p++; return p + 1; }

    /** True if the unit at o begins a new picture (given that a picture's data was seen before it). */
    static boolean newPicture(byte[] b, int o, String fmt) {
        int t = type(b, o, fmt), p = payload(b, o);
        if (fmt.equals("h264")) {
            if (t == 9 || t == 7 || t == 8 || t == 6) return true;
            if ((t == 1 || t == 5) && p + 1 < b.length) return (b[p + 1] & 0x80) != 0;   // first_mb_in_slice == 0
            return false;
        }
        if (fmt.equals("hevc")) {
            if (t == 35 || t == 32 || t == 33 || t == 34 || t == 39) return true;
            if (t < 32 && p + 2 < b.length) return (b[p + 2] & 0x80) != 0;            // first_slice_segment_in_pic_flag
            return false;
        }
        return t == 0x00 || t == 0xB3 || t == 0xB8;                                       // picture, sequence header, GOP
    }

    static boolean configType(int t, String fmt) {
        if (fmt.equals("h264")) return t == 7 || t == 8;
        if (fmt.equals("hevc")) return t == 32 || t == 33 || t == 34;
        return false;
    }

    public static boolean isConfig(byte[] unit, String fmt) {
        List<Integer> s = starts(unit);
        if (s.isEmpty()) return false;
        for (int o : s) if (!configType(type(unit, o, fmt), fmt)) return false;
        return true;
    }

    public static List<byte[]> split(byte[] b, String fmt) {
        List<Integer> s = starts(b);
        List<byte[]> out = new ArrayList<>();
        if (s.isEmpty()) return out;
        int unitStart = s.get(0);
        boolean seenVcl = false, inConfig = configType(type(b, s.get(0), fmt), fmt);
        for (int k = 1; k <= s.size(); k++) {
            int o = k < s.size() ? s.get(k) : b.length;
            if (k == s.size()) { out.add(java.util.Arrays.copyOfRange(b, unitStart, o)); break; }
            int t = type(b, o, fmt);
            boolean cfg = configType(t, fmt);
            int prevT = type(b, s.get(k - 1), fmt);
            if (!configType(prevT, fmt)) seenVcl = seenVcl || isPictureData(prevT, fmt);
            boolean cut;
            if (inConfig) cut = !cfg;                       // parameter sets end: they form one config unit
            else cut = cfg || (seenVcl && newPicture(b, o, fmt));
            if (cut) {
                out.add(java.util.Arrays.copyOfRange(b, unitStart, o));
                unitStart = o;
                seenVcl = false;
                inConfig = cfg;
            }
        }
        return out;
    }

    static boolean isPictureData(int t, String fmt) {
        if (fmt.equals("h264")) return t >= 1 && t <= 5;
        if (fmt.equals("hevc")) return t < 32;
        return t >= 0x01 && t <= 0xAF;   // MPEG-2 slices
    }
}
