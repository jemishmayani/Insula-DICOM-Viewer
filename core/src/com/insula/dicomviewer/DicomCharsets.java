/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;

/**
 * Specific Character Set (0008,0005) to a Java charset (DICOM PS3.3 C.12.1.1.2, PS3.5 6.1). Names are matched as
 * whole terms, not by substring. ISO 2022 code extensions: Japanese (IR 87, IR 159, with IR 13/14) through Java's
 * ISO-2022-JP; Korean (IR 149) and simplified Chinese (IR 58) put their characters in G1 with the high bit set, so
 * after dropping the escape sequences they read as EUC-KR and GB2312. A charset this device lacks falls back to
 * Latin-1, as before.
 */
final class DicomCharsets {
    private DicomCharsets() { }

    static Charset forTerms(String scs) {
        if (scs == null) return null;
        String[] t = scs.split("\\\\");
        boolean any = false;
        for (int i = 0; i < t.length; i++) { t[i] = t[i].trim().toUpperCase(java.util.Locale.ROOT); any |= !t[i].isEmpty(); }
        if (!any) return null;
        for (String x : t) {
            if (x.equals("ISO_IR 192")) return Dicom.UTF8;
            if (x.equals("GB18030") || x.equals("GBK")) return get("GB18030");
        }
        boolean ir13 = false;
        for (String x : t) ir13 |= x.equals("ISO 2022 IR 13") || x.equals("ISO_IR 13");
        for (String x : t) {
            if (x.equals("ISO 2022 IR 87") || x.equals("ISO 2022 IR 159")) return ir13 ? japaneseWithKatakana() : get("ISO-2022-JP");
            if (x.equals("ISO 2022 IR 149")) return stripped("EUC-KR");
            if (x.equals("ISO 2022 IR 58")) return stripped("GB2312");
        }
        String first = t[0].isEmpty() && t.length > 1 ? t[1] : t[0];
        switch (first.replace("ISO 2022 ", "ISO_")) {
            case "ISO_IR 100": return Dicom.LATIN1;
            case "ISO_IR 101": return get("ISO-8859-2");
            case "ISO_IR 109": return get("ISO-8859-3");
            case "ISO_IR 110": return get("ISO-8859-4");
            case "ISO_IR 144": return get("ISO-8859-5");
            case "ISO_IR 127": return get("ISO-8859-6");
            case "ISO_IR 126": return get("ISO-8859-7");
            case "ISO_IR 138": return get("ISO-8859-8");
            case "ISO_IR 148": return get("ISO-8859-9");
            case "ISO_IR 203": return get("ISO-8859-15");
            case "ISO_IR 166": return get("TIS-620");
            case "ISO_IR 13": return get("Shift_JIS");   // half-width katakana and Romaji: a subset of Shift_JIS
            default: return null;
        }
    }

    static Charset get(String name) {
        try { return Charset.forName(name); } catch (Exception e) { return null; }
    }

    /**
     * IR 13 with IR 87: half-width katakana are single bytes 0xA1-0xDF (G1), the kanji and kana come in ISO-2022-JP
     * runs. Each high byte becomes its katakana; everything else goes through Java's ISO-2022-JP decoder.
     */
    static Charset japaneseWithKatakana() {
        final Charset jp = get("ISO-2022-JP");
        if (jp == null) return null;
        return new Charset("x-dicom-ir13-ir87", null) {
            public boolean contains(Charset cs) { return false; }
            public CharsetEncoder newEncoder() { return jp.newEncoder(); }
            public CharsetDecoder newDecoder() {
                return new CharsetDecoder(this, 1f, 1f) {
                    protected CoderResult decodeLoop(ByteBuffer in, CharBuffer out) {
                        StringBuilder sb = new StringBuilder();
                        java.io.ByteArrayOutputStream run = new java.io.ByteArrayOutputStream();
                        while (in.hasRemaining()) {
                            int x = in.get() & 255;
                            if (x >= 0xA1 && x <= 0xDF) { flush(run, sb); sb.append((char) (0xFF61 + x - 0xA1)); }
                            else run.write(x);
                        }
                        flush(run, sb);
                        if (out.remaining() < sb.length()) return CoderResult.OVERFLOW;
                        out.put(sb.toString());
                        return CoderResult.UNDERFLOW;
                    }
                    void flush(java.io.ByteArrayOutputStream run, StringBuilder sb) {
                        if (run.size() == 0) return;
                        sb.append(new String(run.toByteArray(), jp));
                        run.reset();
                    }
                };
            }
        };
    }

    /** A charset that drops ISO 2022 escape sequences, then decodes with the given charset. */
    static Charset stripped(final String base) {
        final Charset b = get(base);
        if (b == null) return null;
        return new Charset("x-dicom-iso2022-" + base, null) {
            public boolean contains(Charset cs) { return false; }
            public CharsetEncoder newEncoder() { return b.newEncoder(); }
            public CharsetDecoder newDecoder() {
                return new CharsetDecoder(this, 1f, 1f) {
                    protected CoderResult decodeLoop(ByteBuffer in, CharBuffer out) {
                        byte[] d = new byte[in.remaining()];
                        int n = 0;
                        while (in.hasRemaining()) {
                            byte x = in.get();
                            if (x == 0x1B) {   // ESC, then 2 or 3 bytes naming the character set
                                if (in.remaining() >= 2) { byte p = in.get(); in.get(); if (p == '$' && in.hasRemaining()) { byte q = in.get(); if (q < 0x40) in.position(in.position() - 1); } }
                                continue;
                            }
                            d[n++] = x;
                        }
                        CharBuffer cb;
                        try { cb = b.newDecoder().onMalformedInput(CodingErrorAction.REPLACE).onUnmappableCharacter(CodingErrorAction.REPLACE).decode(ByteBuffer.wrap(d, 0, n)); }
                        catch (Exception e) { cb = CharBuffer.wrap(new String(d, 0, n, Dicom.LATIN1)); }
                        if (out.remaining() < cb.remaining()) return CoderResult.OVERFLOW;
                        out.put(cb);
                        return CoderResult.UNDERFLOW;
                    }
                };
            }
        };
    }
}
