/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

/** Standard Base64 without line breaks (java.util.Base64 isn't available on Android 7). */
public final class B64 {
    static final char[] A = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();
    static final int[] R = new int[128];
    static { java.util.Arrays.fill(R, -1); for (int i = 0; i < A.length; i++) R[A[i]] = i; }

    public static String encode(byte[] b) {
        StringBuilder s = new StringBuilder((b.length + 2) / 3 * 4);
        for (int i = 0; i < b.length; i += 3) {
            int n = (b[i] & 255) << 16 | (i + 1 < b.length ? (b[i + 1] & 255) << 8 : 0) | (i + 2 < b.length ? b[i + 2] & 255 : 0);
            s.append(A[n >> 18 & 63]).append(A[n >> 12 & 63]).append(i + 1 < b.length ? A[n >> 6 & 63] : '=').append(i + 2 < b.length ? A[n & 63] : '=');
        }
        return s.toString();
    }

    public static byte[] decode(String s) {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(s.length() * 3 / 4);
        int acc = 0, bits = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '=') break;
            if (c >= 128 || R[c] < 0) continue;   // skip whitespace and line breaks
            acc = acc << 6 | R[c]; bits += 6;
            if (bits >= 8) { bits -= 8; o.write(acc >> bits & 255); }
        }
        return o.toByteArray();
    }
}
